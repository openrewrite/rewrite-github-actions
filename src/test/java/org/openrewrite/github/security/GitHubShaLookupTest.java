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

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openrewrite.github.security.GitHubShaLookup.Result;
import org.openrewrite.ipc.http.HttpSender;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.*;
import java.util.function.Supplier;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

class GitHubShaLookupTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    private static final String ENTERPRISE = "https://github.example.com/api/v3";

    private Instant now = Instant.parse("2026-12-17T15:00:00Z");
    private final List<Long> waits = new ArrayList<>();
    private final List<String> requests = new ArrayList<>();
    private final Deque<Supplier<HttpSender.Response>> answers = new ArrayDeque<>();

    private final GitHubShaLookup lookup = new GitHubShaLookup(new Clock() {
        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }, seconds -> {
        waits.add(seconds);
        now = now.plusSeconds(seconds);
    });

    private void answer(int code, String body, Map<String, String> headers) {
        answers.add(() -> {
            Map<String, List<String>> responseHeaders = new HashMap<>();
            // HttpURLConnection reports the status line under a null name
            responseHeaders.put(null, List.of("HTTP/1.1 " + code));
            headers.forEach((name, value) -> responseHeaders.put(name, List.of(value)));
            return new HttpSender.Response(code, new ByteArrayInputStream(body.getBytes(UTF_8)), responseHeaders, () -> {
            });
        });
    }

    private void answer(int code) {
        answer(code, "", Map.of());
    }

    private Result resolve(String ref, @Nullable String apiUrl, @Nullable String token) {
        return resolve(ref, null, apiUrl, token);
    }

    private Result resolve(String ref, @Nullable String gitHubSha, @Nullable String apiUrl, @Nullable String token) {
        return lookup.resolve("my-org/my-action", ref, gitHubSha, apiUrl, token, request -> {
            String authorization = request.getRequestHeaders().get("Authorization");
            requests.add(request.getUrl() + (authorization == null ? "" : " " + authorization));
            return answers.remove().get();
        });
    }

    @Test
    void sendsTheTokenToGitHubByDefault() {
        answer(200, SHA, Map.of());
        assertThat(resolve("release/v1", null, " my-token\n").getSha()).isEqualTo(SHA);
        assertThat(requests).containsExactly(
          "https://api.github.com/repos/my-org/my-action/commits/release/v1 Bearer my-token");
    }

    @Test
    void worksWithoutToken() {
        answer(200, SHA, Map.of());
        assertThat(resolve("v1", "", "").getSha()).isEqualTo(SHA);
        assertThat(requests).containsExactly("https://api.github.com/repos/my-org/my-action/commits/v1");
    }

    @Test
    void fallsBackToGitHubWithoutTheToken() {
        answer(404);
        answer(200, SHA, Map.of());
        assertThat(resolve("v1", ENTERPRISE + "/", "my-token").getSha()).isEqualTo(SHA);
        assertThat(requests).containsExactly(
          ENTERPRISE + "/repos/my-org/my-action/commits/v1 Bearer my-token",
          "https://api.github.com/repos/my-org/my-action/commits/v1");
    }

    @Test
    void sendsNoRequestForAKnownShaOnGitHub() {
        assertThat(resolve("v1", SHA, null, "my-token").getSha()).isEqualTo(SHA);
        assertThat(requests).isEmpty();
    }

    @Test
    void prefersTheServersOwnCopyOverAKnownSha() {
        String enterpriseSha = "f".repeat(40);
        answer(200, enterpriseSha, Map.of());
        assertThat(resolve("v1", SHA, ENTERPRISE, "my-token").getSha()).isEqualTo(enterpriseSha);
    }

    @Test
    void usesAKnownShaWhenTheServerLacksTheRepository() {
        answer(404);
        assertThat(resolve("v1", SHA, ENTERPRISE, "my-token").getSha()).isEqualTo(SHA);
        assertThat(requests).hasSize(1);
    }

    @Test
    void doesNotUseAKnownShaWhenTheServerCannotTell() {
        answer(502);
        assertThat(resolve("v1", SHA, ENTERPRISE, "my-token").getFailure()).isEqualTo("github.example.com answered with HTTP 502");
    }

    @Test
    void reportsBothServersWhenNeitherHasTheRepository() {
        answer(404);
        answer(404);
        assertThat(resolve("v1", ENTERPRISE, "my-token").getFailure()).isEqualTo(
          "Repository not found on github.example.com, or not accessible with this token; " +
            "Repository not found on api.github.com, or not accessible without a token");
    }

    @Test
    void doesNotLookForAMissingTagOnGitHub() {
        answer(422);
        assertThat(resolve("v1", ENTERPRISE, "my-token").getFailure()).isEqualTo("No such tag or branch on github.example.com");
        assertThat(requests).hasSize(1);
    }

    @Test
    void asksOncePerReference() {
        answer(200, SHA, Map.of());
        answer(422);
        for (int i = 0; i < 3; i++) {
            assertThat(resolve("v1", null, null).getSha()).isEqualTo(SHA);
            assertThat(resolve("v2", null, null).getSha()).isNull();
        }
        assertThat(requests).hasSize(2);
    }

    @Test
    void asksGitHubOnlyOnceForAMissingRepository() {
        answer(404);
        assertThat(resolve("v1", null, "my-token").getFailure())
          .isEqualTo("Repository not found on api.github.com, or not accessible with this token");
        assertThat(requests).hasSize(1);
    }

    @Test
    void doesNotReuseAnAnswerForAnotherToken() {
        answer(404);
        answer(200, SHA, Map.of());
        assertThat(resolve("v1", null, null).getSha()).isNull();
        assertThat(resolve("v1", null, "my-token").getSha()).isEqualTo(SHA);
    }

    @Test
    void leavesTheServerAloneUntilTheQuotaResets() {
        Instant reset = now.plusSeconds(1800);
        answer(403, "", Map.of("x-ratelimit-remaining", "0", "x-ratelimit-reset", "" + reset.getEpochSecond()));
        assertThat(resolve("v1", null, null).getFailure())
          .isEqualTo("Rate limited by api.github.com until 2026-12-17T15:30:00Z, a token raises the limit");
        assertThat(resolve("v2", null, null).getFailure()).startsWith("Rate limited");
        assertThat(requests).hasSize(1);
        assertThat(waits).isEmpty();

        now = reset;
        answer(200, SHA, Map.of());
        assertThat(resolve("v1", null, null).getSha()).isEqualTo(SHA);
    }

    @Test
    void leavesTheServerAloneForAnHourWhenItDoesNotSayWhenTheQuotaResets() {
        answer(403, "", Map.of("X-RateLimit-Remaining", "0"));
        assertThat(resolve("v1", null, "my-token").getFailure())
          .isEqualTo("Rate limited by api.github.com until 2026-12-17T16:00:00Z");
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 429})
    void waitsAsLongAsTheServerAsks(int code) {
        answer(code, "", Map.of("Retry-After", "5", "X-RateLimit-Remaining", "0"));
        answer(200, SHA, Map.of());
        assertThat(resolve("v1", null, "my-token").getSha()).isEqualTo(SHA);
        assertThat(waits).containsExactly(5L);
    }

    @Test
    void waitsAtMostAMinuteForTheWholeRun() {
        answer(429, "", Map.of("Retry-After", "40"));
        answer(200, SHA, Map.of());
        assertThat(resolve("v1", null, "my-token").getSha()).isEqualTo(SHA);

        answer(429, "", Map.of("Retry-After", "40"));
        assertThat(resolve("v2", null, "my-token").getFailure())
          .isEqualTo("Rate limited by api.github.com until 2026-12-17T15:01:20Z");
        assertThat(resolve("v3", null, "my-token").getSha()).isNull();
        assertThat(waits).containsExactly(40L);
        assertThat(requests).hasSize(3);
    }

    @Test
    void stopsAskingOnceTheTokenIsRejected() {
        answer(401);
        assertThat(resolve("v1", null, "my-token").getFailure()).isEqualTo("api.github.com rejected the token");
        assertThat(resolve("v2", null, "my-token").getFailure()).isEqualTo("api.github.com rejected the token");
        assertThat(requests).hasSize(1);
    }

    @Test
    void recognizesASecondaryRateLimitByItsMessage() {
        answer(403, "{\"message\": \"You have exceeded a secondary rate limit.\"}", Map.of("X-RateLimit-Remaining", "4200"));
        answer(200, SHA, Map.of());
        assertThat(resolve("v1", null, "my-token").getSha()).isEqualTo(SHA);
        assertThat(waits).containsExactly(60L);
    }

    @Test
    void retriesWithoutATokenThatAnOrganizationRefuses() {
        answer(403);
        answer(200, SHA, Map.of());
        assertThat(resolve("v1", null, "my-token").getSha()).isEqualTo(SHA);
        assertThat(requests).containsExactly(
          "https://api.github.com/repos/my-org/my-action/commits/v1 Bearer my-token",
          "https://api.github.com/repos/my-org/my-action/commits/v1");
    }

    @Test
    void doesNotLookOnGitHubWhenTheServerDeniesAccess() {
        answer(403);
        assertThat(resolve("v1", ENTERPRISE, "my-token").getFailure()).isEqualTo("Access denied by github.example.com");
        assertThat(requests).hasSize(1);
    }

    @Test
    void asksAgainAfterAServerError() {
        answer(502);
        answer(200, SHA, Map.of());
        assertThat(resolve("v1", null, null).getFailure()).isEqualTo("api.github.com answered with HTTP 502");
        assertThat(resolve("v1", null, null).getSha()).isEqualTo(SHA);
    }

    private void fail(RuntimeException e) {
        answers.add(() -> {
            throw e;
        });
    }

    @Test
    void retriesAFailedConnectionOnce() {
        fail(new UncheckedIOException(new IOException("Connect timed out")));
        answer(200, SHA, Map.of());
        assertThat(resolve("v1", null, null).getSha()).isEqualTo(SHA);
    }

    @Test
    void leavesAnUnreachableServerAloneForAMinute() {
        fail(new UncheckedIOException(new IOException("Connection reset")));
        fail(new UncheckedIOException(new IOException("Connection refused")));
        for (String ref : List.of("v1", "v2")) {
            assertThat(resolve(ref, null, null).getFailure()).isEqualTo("Could not reach api.github.com: java.io.IOException: Connection refused");
        }
        assertThat(requests).hasSize(2);

        now = now.plusSeconds(60);
        answer(200, SHA, Map.of());
        assertThat(resolve("v1", null, null).getSha()).isEqualTo(SHA);
    }

    @Test
    void reportsAnAnswerThatIsNotASha() {
        answer(200, "<html>", Map.of());
        assertThat(resolve("v1", ENTERPRISE, null).getFailure())
          .isEqualTo("github.example.com did not answer with a commit SHA, check the GitHub API URL");
    }

    @Test
    void reportsOnlyTheTypeOfAnUnexpectedException() {
        fail(new IllegalStateException("Bearer my-token"));
        fail(new IllegalStateException("Bearer my-token"));
        assertThat(resolve("v1", null, "my-token").getFailure())
          .isEqualTo("Could not reach api.github.com: IllegalStateException");
    }

    @Test
    void neverReportsAMalformedToken() {
        assertThat(resolve("v1", null, "my\ntoken").getFailure())
          .isEqualTo("The GitHub API token contains a line break or another invalid character");
        assertThat(requests).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"../../../user", "${{ inputs.ref }}", "v1 v2"})
    void sendsNoRequestForAnInvalidReference(String ref) {
        assertThat(resolve(ref, null, "my-token").getFailure()).isEqualTo("Not a valid repository, tag or branch name");
        assertThat(requests).isEmpty();
    }

    @Test
    void encodesTheReference() {
        answer(200, SHA, Map.of());
        assertThat(resolve("v1#?x", null, null).getSha()).isEqualTo(SHA);
        assertThat(requests).containsExactly("https://api.github.com/repos/my-org/my-action/commits/v1%23%3Fx");
    }
}
