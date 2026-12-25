/*
 * Copyright 2026 the original author or authors.
 * <p>
 * Licensed under the Moderne Source Available License (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * https://docs.moderne.io/licensing/moderne-source-available-license
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.openrewrite.github.security;

import lombok.RequiredArgsConstructor;
import lombok.ToString;
import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.openrewrite.internal.StringUtils;
import org.openrewrite.ipc.http.HttpSender;

import java.io.UncheckedIOException;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Resolves tags and branches to commit SHAs through the GitHub API.
 * <p>
 * The repositories of a run share one instance, possibly from several threads. Each reference is then requested once,
 * and a server that limits or refuses requests is left alone for the whole run, not asked again for each repository.
 */
@RequiredArgsConstructor
class GitHubShaLookup {
    private static final String GITHUB_API_URL = "https://api.github.com";

    private static final Pattern SHA_PATTERN = Pattern.compile("[a-f0-9]{40}");
    private static final Pattern REPOSITORY_PATTERN = Pattern.compile("[\\w-]+/(?!\\.{1,2}$)[\\w.-]+");
    private static final Pattern INVALID_REF_PATTERN = Pattern.compile("\\.\\.|\\s|\\$\\{\\{");
    private static final Pattern TOKEN_PATTERN = Pattern.compile("[\\x21-\\x7E]+");

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final long DEFAULT_RETRY_SECONDS = 60;
    private static final long QUOTA_WINDOW_SECONDS = 3600;

    private final Clock clock;
    private final Sleeper sleeper;

    private final Map<Reference, Result> results = new ConcurrentHashMap<>();
    private final Map<Server, Outage> outages = new HashMap<>();
    private long waitBudgetSeconds = 60;

    GitHubShaLookup() {
        this(Clock.systemUTC(), TimeUnit.SECONDS::sleep);
    }

    /**
     * Looks up the reference on the given server. A repository that another server than github.com doesn't have is not
     * looked up on github.com: the token may just not have access to it, and an unrelated repository may have its name.
     *
     * @param gitHubSha The SHA the reference is already known to have on github.com. Another server is still asked first,
     *                  as its own copy of a repository may lack that commit.
     */
    Result resolve(String repository, String ref, @Nullable String gitHubSha, @Nullable String apiUrl,
            @Nullable String token, HttpSender httpSender) {
        Server server = new Server(normalizeUrl(apiUrl), StringUtils.isBlank(token) ? null : token.trim());
        if (gitHubSha != null && GITHUB_API_URL.equals(server.apiUrl)) {
            return Result.resolved(gitHubSha);
        }
        if (!REPOSITORY_PATTERN.matcher(repository).matches() || INVALID_REF_PATTERN.matcher(ref).find()) {
            return Result.failed("Not a valid repository, tag or branch name");
        }
        if (server.token != null && !TOKEN_PATTERN.matcher(server.token).matches()) {
            return Result.failed("The GitHub API token contains a line break or another invalid character");
        }
        Result result = resolve(new Reference(server, repository, ref), httpSender);
        if (result.repositoryNotFound && gitHubSha != null) {
            return Result.resolved(gitHubSha);
        }
        if (result.accessDenied && GITHUB_API_URL.equals(server.apiUrl) && server.token != null) {
            // Some organizations refuse certain kinds of tokens even on their public repositories
            Result withoutToken = resolve(new Reference(new Server(GITHUB_API_URL, null), repository, ref), httpSender);
            return withoutToken.sha != null ? withoutToken : result;
        }
        return result;
    }

    static boolean isValidUrl(@Nullable String apiUrl) {
        try {
            URI uri = URI.create(normalizeUrl(apiUrl));
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null &&
                    uri.getQuery() == null && uri.getFragment() == null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String normalizeUrl(@Nullable String apiUrl) {
        return StringUtils.isBlank(apiUrl) ? GITHUB_API_URL : apiUrl.trim().replaceAll("/+$", "");
    }

    private Result resolve(Reference reference, HttpSender httpSender) {
        Result known = results.get(reference);
        if (known != null) {
            return known;
        }
        // GitHub asks for requests to be made one at a time, to stay clear of its secondary rate limits
        synchronized (this) {
            known = results.get(reference);
            if (known != null) {
                return known;
            }
            Outage outage = outages.get(reference.server);
            if (outage != null && clock.instant().isBefore(outage.until)) {
                return Result.failed(outage.reason);
            }
            outages.remove(reference.server);
            Result result = request(reference, httpSender);
            if (result.definitive) {
                results.put(reference, result);
            }
            return result;
        }
    }

    private Result request(Reference reference, HttpSender httpSender) {
        Server server = reference.server;
        String host = URI.create(server.apiUrl).getHost();
        boolean retried = false;
        while (true) {
            long retryAfter;
            try (HttpSender.Response response = httpSender.get(reference.commitUrl())
                         .withHeader("Accept", "application/vnd.github.sha")
                         .withAuthentication("Bearer", server.token)
                         .withConnectTimeout(TIMEOUT)
                         .withReadTimeout(TIMEOUT)
                         .send()) {
                int code = response.getCode();
                if (response.isSuccessful()) {
                    String sha = new String(response.getBodyAsBytes(), StandardCharsets.UTF_8).trim();
                    return SHA_PATTERN.matcher(sha).matches() ? Result.resolved(sha) :
                            Result.unresolvable(host + " did not answer with a commit SHA, check the GitHub API URL");
                }
                if (code == 401) {
                    return stop(server, Instant.MAX, server.token == null ?
                            host + " requires a token" : host + " rejected the token");
                }
                if (code == 404) {
                    return Result.repositoryNotFound("Repository not found on " + host + ", or not accessible " +
                            (server.token == null ? "without a token" : "with this token"));
                }
                if (code == 422) {
                    return Result.unresolvable("No such tag or branch on " + host);
                }
                if (code != 403 && code != 429) {
                    return Result.failed(host + " answered with HTTP " + code);
                }
                Long retryHeader = numericHeader(response, "Retry-After");
                if (retryHeader == null && "0".equals(header(response, "X-RateLimit-Remaining"))) {
                    Long reset = numericHeader(response, "X-RateLimit-Reset");
                    return rateLimited(server, host, reset == null ?
                            clock.instant().plusSeconds(QUOTA_WINDOW_SECONDS) : Instant.ofEpochSecond(reset));
                }
                // Secondary rate limits may only be recognizable by their message
                if (code == 403 && retryHeader == null &&
                        !new String(response.getBodyAsBytes(), StandardCharsets.UTF_8).contains("rate limit")) {
                    return Result.accessDenied("Access denied by " + host);
                }
                retryAfter = retryHeader == null ? DEFAULT_RETRY_SECONDS : Math.max(1, retryHeader);
            } catch (RuntimeException e) {
                if (!retried) {
                    retried = true;
                    continue;
                }
                return stop(server, clock.instant().plusSeconds(DEFAULT_RETRY_SECONDS), "Could not reach " + host + ": " +
                        (e instanceof UncheckedIOException ? e.getCause() : e.getClass().getSimpleName()));
            }
            if (retryAfter > waitBudgetSeconds) {
                return rateLimited(server, host, clock.instant().plusSeconds(retryAfter));
            }
            waitBudgetSeconds -= retryAfter;
            try {
                sleeper.sleep(retryAfter);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return rateLimited(server, host, clock.instant().plusSeconds(retryAfter));
            }
        }
    }

    private Result rateLimited(Server server, String host, Instant until) {
        return stop(server, until, "Rate limited by " + host + " until " + until.truncatedTo(ChronoUnit.SECONDS) +
                (server.token == null ? ", a token raises the limit" : ""));
    }

    private Result stop(Server server, Instant until, String reason) {
        outages.put(server, new Outage(until, reason));
        return Result.failed(reason);
    }

    private static @Nullable Long numericHeader(HttpSender.Response response, String name) {
        String value = header(response, name);
        return value != null && value.matches("\\d{1,10}") ? Long.valueOf(value) : null;
    }

    private static @Nullable String header(HttpSender.Response response, String name) {
        for (Map.Entry<String, List<String>> header : response.getHeaders().entrySet()) {
            if (name.equalsIgnoreCase(header.getKey()) && !header.getValue().isEmpty()) {
                return header.getValue().get(0).trim();
            }
        }
        return null;
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(long seconds) throws InterruptedException;
    }

    @Value
    static class Result {
        @Nullable
        String sha;

        @Nullable
        String failure;

        /**
         * Whether the answer holds for the rest of the run, rather than being worth another request later.
         */
        boolean definitive;

        boolean repositoryNotFound;

        boolean accessDenied;

        static Result resolved(String sha) {
            return new Result(sha, null, true, false, false);
        }

        static Result failed(String failure) {
            return new Result(null, failure, false, false, false);
        }

        static Result unresolvable(String failure) {
            return new Result(null, failure, true, false, false);
        }

        static Result repositoryNotFound(String failure) {
            return new Result(null, failure, true, true, false);
        }

        static Result accessDenied(String failure) {
            return new Result(null, failure, true, false, true);
        }
    }

    @Value
    private static class Server {
        String apiUrl;

        @ToString.Exclude
        @Nullable
        String token;
    }

    @Value
    private static class Reference {
        Server server;
        String repository;
        String ref;

        String commitUrl() {
            try {
                return server.apiUrl + "/repos/" + repository + "/commits/" +
                        URLEncoder.encode(ref, "UTF-8").replace("%2F", "/");
            } catch (UnsupportedEncodingException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @Value
    private static class Outage {
        Instant until;
        String reason;
    }
}
