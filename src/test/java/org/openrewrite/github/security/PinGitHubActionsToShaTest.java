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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openrewrite.DocumentExample;
import org.openrewrite.ExecutionContext;
import org.openrewrite.HttpSenderExecutionContextView;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.config.OptionDescriptor;
import org.openrewrite.github.table.UnresolvedActionShas;
import org.openrewrite.ipc.http.HttpSender;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.openrewrite.yaml.Assertions.yaml;

class PinGitHubActionsToShaTest implements RewriteTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    private final List<HttpSender.Request> requests = new ArrayList<>();
    private final HttpSender gitHub = request -> {
        requests.add(request);
        return "https://api.github.com/repos/my-org/private-action/commits/v1".equals(request.getUrl().toString()) &&
                "Bearer my-token".equals(request.getRequestHeaders().get("Authorization")) ?
                new HttpSender.Response(200, new ByteArrayInputStream(SHA.getBytes(UTF_8)), () -> {
                }) :
                new HttpSender.Response(404, null, () -> {
                });
    };

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new PinGitHubActionsToSha(false, null, null, null, null))
                .executionContext(withHttpSender(gitHub));
    }

    private static ExecutionContext withHttpSender(HttpSender httpSender) {
        return HttpSenderExecutionContextView.view(new InMemoryExecutionContext()).setHttpSender(httpSender);
    }

    @DocumentExample
    @Test
    void shouldPinThirdPartyActionFromStaticMap() {
        rewriteRun(
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: codecov/codecov-action@v4.6.0
                                        name: Upload coverage
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238 # v4.6.0
                                        name: Upload coverage
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldPinOfficialActionsWhenOptedIn() {
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(true, null, null, null, null)),
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@v4.3.1
                                        name: Checkout
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@34e114876b0b11c390a56381ad16ebd13914f8d5 # v4.3.1
                                        name: Checkout
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldPinGitHubOrgWhenOptedIn() {
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(true, null, null, null, null)),
                yaml(
                        """
                                name: Security
                                on: push
                                jobs:
                                  scan:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: github/codeql-action/init@v3.36.2
                                        name: Init CodeQL
                                """,
                        """
                                name: Security
                                on: push
                                jobs:
                                  scan:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: github/codeql-action/init@dd903d2e4f5405488e5ef1422510ee31c8b32357 # v3.36.2
                                        name: Init CodeQL
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/security.yml")
                )
        );
    }

    @Test
    void shouldReportActionsThatCannotBeResolved() {
        rewriteRun(
                spec -> spec.dataTable(UnresolvedActionShas.Row.class, rows -> assertThat(rows).containsExactly(
                        new UnresolvedActionShas.Row(".github/workflows/ci.yml", "my-org/internal-action", "v1",
                                "Repository not found on api.github.com, or not accessible without a token"),
                        new UnresolvedActionShas.Row(".github/workflows/ci.yml",
                                "slsa-framework/slsa-github-generator/.github/workflows/generator_container_slsa3.yml", "v2.1.0",
                                "SLSA generators must be referenced by tag for their provenance to verify"))),
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: my-org/internal-action@v1
                                        name: Internal
                                      - uses: actions/checkout@v4
                                        name: Official
                                  provenance:
                                    uses: slsa-framework/slsa-github-generator/.github/workflows/generator_container_slsa3.yml@v2.1.0
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldLookUpActionsMissingFromStaticMap() {
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(false, null,
                        List.of("my-org/private-action", "codecov/codecov-action"), "my-token", null)),
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: my-org/private-action@v1
                                        name: Private
                                      - uses: my-org/private-action/subpath@v1
                                        name: Private subpath
                                      - uses: codecov/codecov-action@v4.6.0
                                        name: Upload coverage
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: my-org/private-action@%1$s # v1
                                        name: Private
                                      - uses: my-org/private-action/subpath@%1$s # v1
                                        name: Private subpath
                                      - uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238 # v4.6.0
                                        name: Upload coverage
                                """.formatted(SHA),
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
        assertThat(requests).singleElement().satisfies(request ->
                assertThat(request.getRequestHeaders()).containsEntry("Accept", "application/vnd.github.sha"));
    }

    @Test
    void shouldShareLookupsBetweenRepositories() {
        var recipe = new PinGitHubActionsToSha(false, null, null, null, null);
        for (var i = 0; i < 2; i++) {
            rewriteRun(
                    spec -> spec.recipe(recipe).executionContext(withHttpSender(gitHub)),
                    yaml(
                            """
                                    jobs:
                                      build:
                                        steps:
                                          - uses: my-org/private-action@v1
                                    """,
                            sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                    )
            );
        }
        assertThat(requests).hasSize(1);
    }

    @Test
    void shouldIgnoreCaseOfOwnersAndRepositories() {
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(false, List.of("trusted"), null, "my-token", null)),
                yaml(
                        """
                                jobs:
                                  build:
                                    steps:
                                      - uses: Actions/checkout@v4
                                      - uses: Trusted/some-action@v1
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(false, null,
                        List.of("Codecov/*", "Docker/Login-Action"), null, null)),
                yaml(
                        """
                                jobs:
                                  build:
                                    steps:
                                      - uses: codecov/codecov-action@v4.6.0
                                      - uses: docker/login-action@v3.7.0
                                """,
                        """
                                jobs:
                                  build:
                                    steps:
                                      - uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238 # v4.6.0
                                      - uses: docker/login-action@c94ce9fb468520275223c153574b00df6fe4bcc9 # v3.7.0
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
        assertThat(requests).isEmpty();
    }

    @Test
    void tokenIsSecret() {
        var recipe = new PinGitHubActionsToSha(false, null, null, "my-token", null);
        assertThat(recipe.getDescriptor().getOptions())
                .filteredOn(OptionDescriptor::isSecret)
                .extracting(OptionDescriptor::getName)
                .containsExactly("githubApiToken");
        assertThat(recipe.getInstanceName()).doesNotContain("my-token");
        assertThat(recipe.toString()).doesNotContain("my-token");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://github.example.com/api/v3",
            "github.example.com",
            "https://user:password@github.example.com/api/v3",
            "https://github.example.com/api v3"
    })
    void invalidGitHubApiUrl(String url) {
        assertThat(new PinGitHubActionsToSha(false, null, null, null, url).validate().isInvalid()).isTrue();
    }

    @NullSource
    @ParameterizedTest
    @ValueSource(strings = {"", "https://github.example.com/api/v3", "https://api.example.ghe.com/"})
    void validGitHubApiUrl(@Nullable String url) {
        assertThat(new PinGitHubActionsToSha(false, null, null, null, url).validate().isValid()).isTrue();
    }

    @Test
    void shouldPinMultipleThirdPartyActions() {
        rewriteRun(
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@v4.3.1
                                        name: Checkout
                                      - uses: docker/setup-buildx-action@v3.12.0
                                        name: Setup Buildx
                                      - uses: docker/build-push-action@v5.4.0
                                        name: Build image
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@v4.3.1
                                        name: Checkout
                                      - uses: docker/setup-buildx-action@8d2750c68a42422c14e847fe6c8ac0403b4cbd6f # v3.12.0
                                        name: Setup Buildx
                                      - uses: docker/build-push-action@ca052bb54ab0790a636c9b5f226502c73d547a25 # v5.4.0
                                        name: Build image
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldPinCompositeActionInNestedFolder() {
        rewriteRun(
                yaml(
                        """
                                name: Setup
                                description: Composite action
                                runs:
                                  using: composite
                                  steps:
                                    - uses: codecov/codecov-action@v4.6.0
                                      shell: bash
                                """,
                        """
                                name: Setup
                                description: Composite action
                                runs:
                                  using: composite
                                  steps:
                                    - uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238 # v4.6.0
                                      shell: bash
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/actions/setup/action.yml")
                )
        );
    }

    @Test
    void shouldPinActionWithSubpath() {
        rewriteRun(
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/actions/setup-gradle@v3.5.0
                                        name: Setup Gradle
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/actions/setup-gradle@d9c87d481d55275bb5441eef3fe0e46805f9ef70 # v3.5.0
                                        name: Setup Gradle
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldPinActionAsLastEntryInMapping() {
        rewriteRun(
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - name: Upload coverage
                                        uses: codecov/codecov-action@v4.6.0
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - name: Upload coverage
                                        uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238 # v4.6.0
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldPlaceCommentOnSameLineWhenUsesIsLastEntryAndAnotherStepFollows() {
        rewriteRun(
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - name: Coverage
                                        uses: codecov/codecov-action@v4.6.0
                                      - uses: docker/setup-buildx-action@v3.12.0
                                        name: Buildx
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - name: Coverage
                                        uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238 # v4.6.0
                                      - uses: docker/setup-buildx-action@8d2750c68a42422c14e847fe6c8ac0403b4cbd6f # v3.12.0
                                        name: Buildx
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldPlaceCommentOnSameLineWhenTopLevelEntryFollowsJobs() {
        rewriteRun(
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - name: Coverage
                                        uses: codecov/codecov-action@v4.6.0
                                env:
                                  FOO: bar
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - name: Coverage
                                        uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238 # v4.6.0
                                env:
                                  FOO: bar
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldReplaceExistingInlineCommentWithVersionTag() {
        rewriteRun(
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: codecov/codecov-action@v4.6.0 # uploads coverage
                                        name: Coverage
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238 # v4.6.0
                                        name: Coverage
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldReplaceExistingInlineCommentWhenUsesIsLastEntry() {
        rewriteRun(
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - name: Coverage
                                        uses: codecov/codecov-action@v4.6.0 # uploads coverage
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - name: Coverage
                                        uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238 # v4.6.0
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldPreserveCommentOnDifferentLine() {
        rewriteRun(
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      # uploads coverage to codecov.io
                                      - uses: codecov/codecov-action@v4.6.0
                                        name: Coverage
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      # uploads coverage to codecov.io
                                      - uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238 # v4.6.0
                                        name: Coverage
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldPinReusableWorkflowReference() {
        rewriteRun(
                yaml(
                        """
                                name: Release
                                on:
                                  push:
                                    tags: ['v*']
                                jobs:
                                  provenance:
                                    permissions:
                                      actions: read
                                      id-token: write
                                      contents: write
                                    uses: slsa-framework/slsa-github-generator/.github/workflows/generator_generic_slsa3.yml@v2.1.0
                                    with:
                                      base64-subjects: ${{ needs.build.outputs.hashes }}
                                """,
                        """
                                name: Release
                                on:
                                  push:
                                    tags: ['v*']
                                jobs:
                                  provenance:
                                    permissions:
                                      actions: read
                                      id-token: write
                                      contents: write
                                    uses: slsa-framework/slsa-github-generator/.github/workflows/generator_generic_slsa3.yml@f7dd8c54c2067bafc12ca7a55595d5ee9b75204a # v2.1.0
                                    with:
                                      base64-subjects: ${{ needs.build.outputs.hashes }}
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/release.yml")
                )
        );
    }

    @Test
    void shouldOnlyPinAllowListedActions() {
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(false, null, List.of("codecov/codecov-action", "docker/login-action"), null, null)),
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: codecov/codecov-action@v4.6.0
                                        name: Coverage
                                      - uses: docker/login-action@v3.7.0
                                        name: Docker login
                                      - uses: docker/setup-buildx-action@v3.12.0
                                        name: Setup Buildx (not allow-listed)
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238 # v4.6.0
                                        name: Coverage
                                      - uses: docker/login-action@c94ce9fb468520275223c153574b00df6fe4bcc9 # v3.7.0
                                        name: Docker login
                                      - uses: docker/setup-buildx-action@v3.12.0
                                        name: Setup Buildx (not allow-listed)
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldSupportOrgWildcardInAllowList() {
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(false, null, List.of("docker/*"), null, null)),
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: docker/login-action@v3.7.0
                                        name: Docker login
                                      - uses: docker/setup-buildx-action@v3.12.0
                                        name: Setup Buildx
                                      - uses: codecov/codecov-action@v4.6.0
                                        name: Not in docker org
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: docker/login-action@c94ce9fb468520275223c153574b00df6fe4bcc9 # v3.7.0
                                        name: Docker login
                                      - uses: docker/setup-buildx-action@8d2750c68a42422c14e847fe6c8ac0403b4cbd6f # v3.12.0
                                        name: Setup Buildx
                                      - uses: codecov/codecov-action@v4.6.0
                                        name: Not in docker org
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void allowListMatchesActionWithSubpathByOwnerRepo() {
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(false, null, List.of("gradle/actions"), null, null)),
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/actions/setup-gradle@v3.5.0
                                        name: Setup Gradle
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/actions/setup-gradle@d9c87d481d55275bb5441eef3fe0e46805f9ef70 # v3.5.0
                                        name: Setup Gradle
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void allowListWithSubpathPatternIsExact() {
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(false, null, List.of("gradle/actions/setup-gradle"), null, null)),
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/actions/setup-gradle@v3.5.0
                                        name: Allowed
                                      - uses: gradle/actions/wrapper-validation@v3
                                        name: Different subpath, not allow-listed
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/actions/setup-gradle@d9c87d481d55275bb5441eef3fe0e46805f9ef70 # v3.5.0
                                        name: Allowed
                                      - uses: gradle/actions/wrapper-validation@v3
                                        name: Different subpath, not allow-listed
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void allowListPinsOfficialActionWithoutPinOfficialFlag() {
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(false, null, List.of("actions/checkout"), null, null)),
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@v4.3.1
                                        name: Checkout
                                      - uses: actions/setup-java@v4
                                        name: Not on allow list
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@34e114876b0b11c390a56381ad16ebd13914f8d5 # v4.3.1
                                        name: Checkout
                                      - uses: actions/setup-java@v4
                                        name: Not on allow list
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void emptyAllowListBehavesAsDefault() {
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(false, null, List.of(), null, null)),
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: codecov/codecov-action@v4.6.0
                                        name: Coverage
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238 # v4.6.0
                                        name: Coverage
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldUseMostSpecificPatchTagInComment() {
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(true, null, null, null, null)),
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@v2
                                        name: Checkout
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@0717577d45739eb3c851188b29f50ed6c0b2194e # v2.8.0
                                        name: Checkout
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldKeepAlreadySpecificPatchTagInComment() {
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(true, null, null, null, null)),
                yaml(
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@v2.8.0
                                        name: Checkout
                                """,
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@0717577d45739eb3c851188b29f50ed6c0b2194e # v2.8.0
                                        name: Checkout
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void resolveDisplayTagPicksMostSpecificTagForSha() {
        // given
        var knownShas = Map.of(
                "actions/checkout@v2", "0717577d45739eb3c851188b29f50ed6c0b2194e",
                "actions/checkout@v2.8.0", "0717577d45739eb3c851188b29f50ed6c0b2194e",
                "actions/checkout@v2.7.0", "ee0669bd1cc54295c223e0bb666b733df41de1c5");

        // when
        String tag = PinGitHubActionsToSha.resolveDisplayTag(
                knownShas, "actions/checkout", "0717577d45739eb3c851188b29f50ed6c0b2194e", "v2");

        // then
        assertThat(tag).isEqualTo("v2.8.0");
    }

    @Test
    void resolveDisplayTagFallsBackToOriginalRefWhenShaUnknown() {
        // given
        var knownShas = Map.of(
                "actions/checkout@v2", "0717577d45739eb3c851188b29f50ed6c0b2194e");
        String today = LocalDate.now(ZoneOffset.UTC).toString();

        // when
        String tagRef = PinGitHubActionsToSha.resolveDisplayTag(
                knownShas, "some/action", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "v9");
        String branchRef = PinGitHubActionsToSha.resolveDisplayTag(
                knownShas, "some/action", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "main");

        // then
        assertThat(tagRef).isEqualTo("v9");
        assertThat(branchRef).isEqualTo("main @ " + today);
    }

    @Test
    void isMoreSpecificPrefersMoreDotsThenGreaterTag() {
        assertThat(PinGitHubActionsToSha.isMoreSpecific("v4.4.0", "v4")).isTrue();
        assertThat(PinGitHubActionsToSha.isMoreSpecific("v4", "v4.4.0")).isFalse();
        assertThat(PinGitHubActionsToSha.isMoreSpecific("v4.5.0", "v4.4.0")).isTrue();
        assertThat(PinGitHubActionsToSha.isMoreSpecific("v4.4.0", "v4.4.0")).isFalse();
    }

    @Test
    void formatRefCommentEmitsTagRefsUnchanged() {
        assertThat(PinGitHubActionsToSha.formatRefComment("v4")).isEqualTo("v4");
        assertThat(PinGitHubActionsToSha.formatRefComment("v1.2.3")).isEqualTo("v1.2.3");
        assertThat(PinGitHubActionsToSha.formatRefComment("2.1.0")).isEqualTo("2.1.0");
        assertThat(PinGitHubActionsToSha.formatRefComment("v2024.01")).isEqualTo("v2024.01");
    }

    @Test
    void formatRefCommentStampsDateOnBranchRefs() {
        String today = LocalDate.now(ZoneOffset.UTC).toString();
        assertThat(PinGitHubActionsToSha.formatRefComment("main")).isEqualTo("main @ " + today);
        assertThat(PinGitHubActionsToSha.formatRefComment("master")).isEqualTo("master @ " + today);
        assertThat(PinGitHubActionsToSha.formatRefComment("develop")).isEqualTo("develop @ " + today);
        assertThat(PinGitHubActionsToSha.formatRefComment("release/foo")).isEqualTo("release/foo @ " + today);
    }

    @Test
    void shouldMixPinnedAndUnpinnedActions() {
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(true, null, null, null, null)),
                yaml(
                        """
                                name: Full Pipeline
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@v4.3.1
                                        name: Checkout
                                      - uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238
                                        name: Already pinned
                                      - uses: ./local-action
                                        name: Local
                                      - uses: docker/login-action@v3.7.0
                                        name: Docker login
                                """,
                        """
                                name: Full Pipeline
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@34e114876b0b11c390a56381ad16ebd13914f8d5 # v4.3.1
                                        name: Checkout
                                      - uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238
                                        name: Already pinned
                                      - uses: ./local-action
                                        name: Local
                                      - uses: docker/login-action@c94ce9fb468520275223c153574b00df6fe4bcc9 # v3.7.0
                                        name: Docker login
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldSkipActionsFromTrustedOwners() {
        final var trustedOwners = List.of("docker");
        final var pinOfficialActions = true;
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(pinOfficialActions,
                        trustedOwners, null, null, null)),
                yaml(
                        //language=yaml
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@v4.3.1
                                        name: Checkout
                                       # should be skipped because 'docker' is a trusted owner
                                      - uses: docker/login-action@v3.7.0
                                        name: Login to Docker
                                      - uses: codecov/codecov-action@v4.6.0
                                        name: Upload coverage
                                """,
                        //language=yaml
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@34e114876b0b11c390a56381ad16ebd13914f8d5 # v4.3.1
                                        name: Checkout
                                       # should be skipped because 'docker' is a trusted owner
                                      - uses: docker/login-action@v3.7.0
                                        name: Login to Docker
                                      - uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238 # v4.6.0
                                        name: Upload coverage
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void shouldSkipActionFromTrustedOwnersAndOverrideIncludedActions() {
        final var trustedOwners = List.of("docker");
        final var includedActions = List.of("codecov/codecov-action", "docker/login-action");
        rewriteRun(
                spec -> spec.recipe(new PinGitHubActionsToSha(false,
                        trustedOwners, includedActions, null, null)),
                yaml(
                        //language=yaml
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@v4.3.1
                                        name: Checkout
                                       # should be skipped because 'docker' is a trusted owner, though it's included
                                      - uses: docker/login-action@v3.7.0
                                        name: Login to Docker
                                      - uses: codecov/codecov-action@v4.6.0
                                        name: Upload coverage
                                """,
                        //language=yaml
                        """
                                name: CI
                                on: push
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: actions/checkout@v4.3.1
                                        name: Checkout
                                       # should be skipped because 'docker' is a trusted owner, though it's included
                                      - uses: docker/login-action@v3.7.0
                                        name: Login to Docker
                                      - uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238 # v4.6.0
                                        name: Upload coverage
                                """,
                        sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                )
        );
    }

    @Nested
    class NoChange {

        @Test
        void shouldNotPinOfficialActionsByDefault() {
            rewriteRun(
                    yaml(
                            """
                                    name: CI
                                    on: push
                                    jobs:
                                      build:
                                        runs-on: ubuntu-latest
                                        steps:
                                          - uses: actions/checkout@v4.3.1
                                            name: Checkout
                                    """,
                            sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                    )
            );
        }

        @Test
        void shouldNotPinGitHubOrgByDefault() {
            rewriteRun(
                    yaml(
                            """
                                    name: Security
                                    on: push
                                    jobs:
                                      scan:
                                        runs-on: ubuntu-latest
                                        steps:
                                          - uses: github/codeql-action/init@v3.36.2
                                            name: Init CodeQL
                                    """,
                            sourceSpecs -> sourceSpecs.path(".github/workflows/security.yml")
                    )
            );
        }

        @Test
        void shouldNotModifyAlreadyPinnedAction() {
            rewriteRun(
                    yaml(
                            """
                                    name: CI
                                    on: push
                                    jobs:
                                      build:
                                        runs-on: ubuntu-latest
                                        steps:
                                          - uses: codecov/codecov-action@b9fd7d16f6d7d1b5d2bec1a2887e65ceed900238
                                            name: Upload coverage
                                    """,
                            sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                    )
            );
        }

        @Test
        void shouldSkipLocalActions() {
            rewriteRun(
                    yaml(
                            """
                                    name: CI
                                    on: push
                                    jobs:
                                      build:
                                        runs-on: ubuntu-latest
                                        steps:
                                          - uses: ./local-action
                                            name: Run local
                                    """,
                            sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                    )
            );
        }

        @Test
        void shouldSkipDockerReferences() {
            rewriteRun(
                    yaml(
                            """
                                    name: CI
                                    on: push
                                    jobs:
                                      build:
                                        runs-on: ubuntu-latest
                                        steps:
                                          - uses: docker://alpine:latest
                                            name: Run in Docker
                                    """,
                            sourceSpecs -> sourceSpecs.path(".github/workflows/ci.yml")
                    )
            );
        }

        @Test
        void shouldIgnoreNonWorkflowFiles() {
            rewriteRun(
                    yaml(
                            """
                                    config:
                                      uses: codecov/codecov-action@v4.6.0
                                    """,
                            sourceSpecs -> sourceSpecs.path("config.yml")
                    )
            );
        }
    }
}
