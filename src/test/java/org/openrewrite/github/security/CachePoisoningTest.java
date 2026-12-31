/*
 * Copyright 2025 the original author or authors.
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

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openrewrite.DocumentExample;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.yaml.Assertions.yaml;

class CachePoisoningTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new CachePoisoning());
    }

    @DocumentExample
    @Test
    void shouldDetectCacheInReleaseWorkflow() {
        rewriteRun(
          yaml(
            """
              on: release
              jobs:
                publish:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
                    - uses: actions/cache@v4
                      with:
                        path: ~/.cargo
                        key: cargo-${{ hashFiles('Cargo.lock') }}
                    - uses: softprops/action-gh-release@v1
                      with:
                        files: dist/*
              """,
            """
              on: release
              jobs:
                publish:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions/cache@v4
                      with:
                        path: ~/.cargo
                        key: cargo-${{ hashFiles('Cargo.lock') }}
                    - uses: softprops/action-gh-release@v1
                      with:
                        files: dist/*
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldDetectCacheInTagPushWorkflow() {
        rewriteRun(
          yaml(
            """
              on:
                push:
                  tags: ['v*']
              jobs:
                publish:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
                    - uses: actions/setup-node@v4
                      with:
                        node-version: '18'
                        cache: npm
                    - run: npm ci
                    - run: npm publish
              """,
            """
              on:
                push:
                  tags: ['v*']
              jobs:
                publish:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions/setup-node@v4
                      with:
                        node-version: '18'
                        cache: npm
                    - run: npm ci
                    - run: npm publish
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldDetectCacheInReleaseBranchWorkflow() {
        rewriteRun(
          yaml(
            """
              on:
                push:
                  branches: ['release/*', 'main']
              jobs:
                build:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
                    - uses: actions/setup-go@v4
                      with:
                        go-version: '1.21'
                        cache: true
                    - run: go build
                    - uses: goreleaser/goreleaser-action@v5
                      if: startsWith(github.ref, 'refs/heads/release/')
              """,
            """
              on:
                push:
                  branches: ['release/*', 'main']
              jobs:
                build:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions/setup-go@v4
                      with:
                        go-version: '1.21'
                        cache: true
                    - run: go build
                    - uses: goreleaser/goreleaser-action@v5
                      if: startsWith(github.ref, 'refs/heads/release/')
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldDetectCacheWithPublisherAction() {
        rewriteRun(
          yaml(
            """
              on: push
              jobs:
                publish:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
                    - uses: actions/setup-python@v4
                      with:
                        python-version: '3.11'
                        cache: pip
                    - run: pip install build
                    - run: python -m build
                    - uses: pypa/gh-action-pypi-publish@release/v1
                      with:
                        password: ${{ secrets.PYPI_API_TOKEN }}
              """,
            """
              on: push
              jobs:
                publish:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions/setup-python@v4
                      with:
                        python-version: '3.11'
                        cache: pip
                    - run: pip install build
                    - run: python -m build
                    - uses: pypa/gh-action-pypi-publish@release/v1
                      with:
                        password: ${{ secrets.PYPI_API_TOKEN }}
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldDetectMultipleCacheActions() {
        rewriteRun(
          yaml(
            """
              on: release
              jobs:
                publish:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
                    - uses: actions/cache@v4
                      with:
                        path: ~/.cargo
                        key: cargo-${{ hashFiles('Cargo.lock') }}
                    - uses: Swatinem/rust-cache@v2
                    - uses: actions/setup-node@v4
                      with:
                        cache: npm
                    - run: cargo build --release
                    - uses: softprops/action-gh-release@v1
              """,
            """
              on: release
              jobs:
                publish:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions/cache@v4
                      with:
                        path: ~/.cargo
                        key: cargo-${{ hashFiles('Cargo.lock') }}
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: Swatinem/rust-cache@v2
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions/setup-node@v4
                      with:
                        cache: npm
                    - run: cargo build --release
                    - uses: softprops/action-gh-release@v1
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldHandleComplexWorkflowStructure() {
        rewriteRun(
          yaml(
            """
              name: Release Workflow
              on:
                release:
                  types: [published]
              permissions:
                contents: write
              jobs:
                build:
                  runs-on: ubuntu-latest
                  strategy:
                    matrix:
                      target: [x86_64-unknown-linux-gnu, aarch64-apple-darwin]
                  steps:
                    - uses: actions/checkout@v4
                    - uses: actions-rust-lang/setup-rust-toolchain@v1
                      with:
                        cache: true
                    - run: cargo build --target ${{ matrix.target }}

                publish:
                  needs: build
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
                    - uses: softprops/action-gh-release@v1
                      with:
                        files: |
                          target/*/release/myapp
              """,
            """
              name: Release Workflow
              on:
                release:
                  types: [published]
              permissions:
                contents: write
              jobs:
                build:
                  runs-on: ubuntu-latest
                  strategy:
                    matrix:
                      target: [x86_64-unknown-linux-gnu, aarch64-apple-darwin]
                  steps:
                    - uses: actions/checkout@v4
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions-rust-lang/setup-rust-toolchain@v1
                      with:
                        cache: true
                    - run: cargo build --target ${{ matrix.target }}

                publish:
                  needs: build
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
                    - uses: softprops/action-gh-release@v1
                      with:
                        files: |
                          target/*/release/myapp
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldDetectDockerBuildPushScenario() {
        rewriteRun(
          yaml(
            """
              on:
                push:
                  tags: ['v*']
              jobs:
                docker:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
                    - uses: docker/setup-buildx-action@v3
                    - uses: actions/cache@v4
                      with:
                        path: /tmp/.buildx-cache
                        key: buildx-${{ github.sha }}
                    - uses: docker/build-push-action@v5
                      with:
                        push: true
                        tags: myorg/myapp:${{ github.ref_name }}
              """,
            """
              on:
                push:
                  tags: ['v*']
              jobs:
                docker:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
                    - uses: docker/setup-buildx-action@v3
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions/cache@v4
                      with:
                        path: /tmp/.buildx-cache
                        key: buildx-${{ github.sha }}
                    - uses: docker/build-push-action@v5
                      with:
                        push: true
                        tags: myorg/myapp:${{ github.ref_name }}
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldFlagStepsThatCacheByDefaultOrByInput() {
        rewriteRun(
          yaml(
            """
              on: release
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/setup-java@v4
                      with:
                        cache: gradle
                    - uses: actions/setup-go@v5
                    - uses: actions/setup-node@v6
                    - uses: actions/setup-dotnet@v4
                      with:
                        cache: ${{ inputs.cache }}
                    - uses: astral-sh/setup-uv@v6
                    - uses: ruby/setup-ruby@v1
                      with:
                        bundler-cache: true
                    - uses: mlugg/setup-zig@v2
                    - uses: oven-sh/setup-bun@v2
                    - uses: gradle/actions/setup-gradle@v4
                    - uses: docker/setup-buildx-action@v3
                      with:
                        version: v0.19.0
                    - uses: actions-rust-lang/setup-rust-toolchain@v1
                    - uses: Mozilla-Actions/sccache-action@v0.0.9
                    - uses: jdx/mise-action@v2
              """,
            """
              on: release
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions/setup-java@v4
                      with:
                        cache: gradle
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions/setup-go@v5
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions/setup-node@v6
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions/setup-dotnet@v4
                      with:
                        cache: ${{ inputs.cache }}
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: astral-sh/setup-uv@v6
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: ruby/setup-ruby@v1
                      with:
                        bundler-cache: true
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: mlugg/setup-zig@v2
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: oven-sh/setup-bun@v2
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: gradle/actions/setup-gradle@v4
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: docker/setup-buildx-action@v3
                      with:
                        version: v0.19.0
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions-rust-lang/setup-rust-toolchain@v1
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: Mozilla-Actions/sccache-action@v0.0.9
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: jdx/mise-action@v2
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldNotFlagJobsWithoutCacheAccess() {
        rewriteRun(
          yaml(
            """
              on: release
              cache-mode: none
              jobs:
                build:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/setup-go@v5
                test:
                  runs-on: ubuntu-latest
                  cache-mode: read
                  steps:
                    - uses: actions/setup-go@v5
              """,
            """
              on: release
              cache-mode: none
              jobs:
                build:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/setup-go@v5
                test:
                  runs-on: ubuntu-latest
                  cache-mode: read
                  steps:
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions/setup-go@v5
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @CsvSource(delimiter = '|', textBlock = """
      v6 | push: ${{ github.event_name != 'pull_request' }}
      v6 | outputs: type=registry
      v6 | outputs: type=image,push-by-digest=true,name-canonical=true,push=true
      v1 | repository: myorg/myapp
      """, quoteCharacter = '"')
    @ParameterizedTest
    void shouldFlagDockerBuildThatMayPush(String version, String input) {
        rewriteRun(
          yaml(
            """
              on: pull_request
              jobs:
                build:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/setup-go@v5
                    - uses: docker/build-push-action@%s
                      with:
                        %s
              """.formatted(version, input),
            """
              on: pull_request
              jobs:
                build:
                  runs-on: ubuntu-latest
                  steps:
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions/setup-go@v5
                    - uses: docker/build-push-action@%s
                      with:
                        %s
              """.formatted(version, input),
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldFlagOldDockerActionThatPushesByDefault() {
        rewriteRun(
          yaml(
            """
              on: pull_request
              jobs:
                build:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/setup-go@v5
                    - uses: docker/build-push-action@92e71463491f2d026a477188b8ad3a0fdd9d672c # v1.1.0
                      with:
                        repository: myorg/myapp
                    - run: echo done
              """,
            """
              on: pull_request
              jobs:
                build:
                  runs-on: ubuntu-latest
                  steps:
                    - ~~(This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. Turn off caching for this step.)~~>uses: actions/setup-go@v5
                    - uses: docker/build-push-action@92e71463491f2d026a477188b8ad3a0fdd9d672c # v1.1.0
                      with:
                        repository: myorg/myapp
                    - run: echo done
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Nested
    class NoChange {

        @Test
        void shouldNotFlagCacheInNonPublishingWorkflow() {
            rewriteRun(
              yaml(
                """
                  on:
                    push:
                      branches: [main]
                    pull_request:
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      steps:
                        - uses: actions/checkout@v4
                        - uses: actions/cache@v4
                          with:
                            path: ~/.cargo
                            key: cargo-${{ hashFiles('Cargo.lock') }}
                        - uses: actions/setup-node@v4
                          with:
                            cache: npm
                        - run: npm test
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagNonCacheActions() {
            rewriteRun(
              yaml(
                """
                  on: release
                  jobs:
                    publish:
                      runs-on: ubuntu-latest
                      steps:
                        - uses: actions/checkout@v4
                        - uses: actions/download-artifact@v4
                        - run: echo "Building release"
                        - uses: softprops/action-gh-release@v1
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagStepsThatUseNoCache() {
            rewriteRun(
              yaml(
                """
                  on: release
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      steps:
                        - uses: actions/cache@v4
                          with:
                            path: ~/.cargo
                            key: cargo
                            lookup-only: true
                        - uses: actions/setup-java@v4
                          with:
                            distribution: temurin
                            java-version: 21
                        - uses: actions/setup-go@v5
                          with:
                            cache: false
                        - uses: actions/setup-go@v3
                        - uses: astral-sh/setup-uv@v4
                        - uses: astral-sh/setup-uv@v10
                        - uses: actions/setup-node@v4
                          with:
                            node-version: 22
                        - uses: actions/setup-node@49933ea5288caeca8642d1e84afbd3f7d6820020 # v4.4.0
                        - uses: actions/setup-node@v6
                          with:
                            package-manager-cache: false
                        - uses: actions/setup-python@v5
                        - uses: actions/setup-dotnet@v4
                        - uses: astral-sh/setup-uv@v6
                          with:
                            enable-cache: false
                        - uses: Swatinem/rust-cache@v2
                          with:
                            lookup-only: true
                        - uses: ruby/setup-ruby@v1
                          with:
                            ruby-version: 3.4
                        - uses: PyO3/maturin-action@v1
                        - uses: mlugg/setup-zig@v2
                          with:
                            use-cache: false
                        - uses: oven-sh/setup-bun@v2
                          with:
                            no-cache: true
                        - uses: DeterminateSystems/magic-nix-cache-action@v13
                          with:
                            use-gha-cache: false
                        - uses: graalvm/setup-graalvm@v1
                        - uses: gradle/actions/setup-gradle@v4
                          with:
                            cache-disabled: true
                        - uses: docker/setup-buildx-action@v3
                        - uses: actions-rust-lang/setup-rust-toolchain@v1
                          with:
                            cache: false
                        - uses: jdx/mise-action@v2
                          with:
                            cache: false
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagDockerBuildThatPushesNothing() {
            rewriteRun(
              yaml(
                """
                  on: pull_request
                  jobs:
                    build:
                      runs-on: ubuntu-latest
                      steps:
                        - uses: actions/setup-go@v5
                        - uses: docker/build-push-action@v6
                          with:
                            push: false
                            tags: myorg/myapp:test
                        - uses: docker/build-push-action@v6
                          with:
                            load: true
                        - uses: docker/build-push-action@v6
                          with:
                            outputs: type=local,dest=out
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldReadVersionFromCommentOfDockerStep() {
            rewriteRun(
              yaml(
                """
                  on: pull_request
                  jobs:
                    build:
                      runs-on: ubuntu-latest
                      steps:
                        - uses: actions/setup-go@v5
                        - uses: docker/build-push-action@263435318d21b8e681c14492fe198d362a7d2c83 # v6.18.0
                          with:
                            tags: myorg/myapp:test
                        - uses: slackapi/slack-github-action@485a9d42d3a73031f12ec201c457e2162c45d02d # v1.25.0
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }
    }
}
