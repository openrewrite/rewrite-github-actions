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
package org.openrewrite.github;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.yaml.Assertions.yaml;

class SetupJavaUpgradeJavaVersionTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new SetupJavaUpgradeJavaVersion(21));
    }

    @DocumentExample
    @Test
    void updatesOldMajorVersion() {
        rewriteRun(
                //language=yaml
                yaml(
                        """
                                jobs:
                                  build:
                                    steps:
                                      - uses: actions/checkout@v2
                                        with:
                                          fetch-depth: 0
                                      - name: set-up-temurin-jdk
                                        uses: actions/setup-java@v2.3.0
                                        with:
                                          java-version: "11"
                                          distribution: temurin
                                      - name: set-up-zulu-jdk
                                        uses: actions/setup-java@v3
                                        with:
                                          java-version: "19"
                                          distribution: zulu
                                      - name: build
                                        run: ./gradlew build test
                                """,
                        """
                                jobs:
                                  build:
                                    steps:
                                      - uses: actions/checkout@v2
                                        with:
                                          fetch-depth: 0
                                      - name: set-up-temurin-jdk
                                        uses: actions/setup-java@v2.3.0
                                        with:
                                          java-version: "21"
                                          distribution: temurin
                                      - name: set-up-zulu-jdk
                                        uses: actions/setup-java@v3
                                        with:
                                          java-version: "21"
                                          distribution: zulu
                                      - name: build
                                        run: ./gradlew build test
                                """,
                        spec -> spec.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void updatesReferencedMatrixInItsOwnJob() {
        rewriteRun(
                yaml(
                        """
                                jobs:
                                  build:
                                    strategy:
                                      matrix:
                                        java: [ '17', '26' ]
                                    steps:
                                      - uses: actions/setup-java@v4
                                        with:
                                          java-version: ${{matrix.java}}
                                  other:
                                    strategy:
                                      matrix:
                                        java: [ '17' ]
                                    steps:
                                      - run: echo unchanged
                                """,
                        """
                                jobs:
                                  build:
                                    strategy:
                                      matrix:
                                        java: [ '21', '26' ]
                                    steps:
                                      - uses: actions/setup-java@v4
                                        with:
                                          java-version: ${{matrix.java}}
                                  other:
                                    strategy:
                                      matrix:
                                        java: [ '17' ]
                                    steps:
                                      - run: echo unchanged
                                """,
                        spec -> spec.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void updatesOldPatchVersion() {
        rewriteRun(
                //language=yaml
                yaml(
                        """
                                jobs:
                                  build:
                                    steps:
                                      - uses: actions/checkout@v2
                                        with:
                                          fetch-depth: 0
                                      - name: set-up-jdk
                                        uses: actions/setup-java@v2.3.0
                                        with:
                                          java-version: "11.0.17"
                                      - name: build
                                        run: ./gradlew build test
                                """,
                        """
                                jobs:
                                  build:
                                    steps:
                                      - uses: actions/checkout@v2
                                        with:
                                          fetch-depth: 0
                                      - name: set-up-jdk
                                        uses: actions/setup-java@v2.3.0
                                        with:
                                          java-version: "21"
                                      - name: build
                                        run: ./gradlew build test
                                """,
                        spec -> spec.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void updatesOldPatchVersionWithMetadata() {
        rewriteRun(
                //language=yaml
                yaml(
                        """
                                jobs:
                                  build:
                                    steps:
                                      - uses: actions/checkout@v2
                                        with:
                                          fetch-depth: 0
                                      - name: set-up-jdk
                                        uses: actions/setup-java@v2.3.0
                                        with:
                                          java-version: "15.0.0-ea.2"
                                      - name: build
                                        run: ./gradlew build test
                                """,
                        """
                                jobs:
                                  build:
                                    steps:
                                      - uses: actions/checkout@v2
                                        with:
                                          fetch-depth: 0
                                      - name: set-up-jdk
                                        uses: actions/setup-java@v2.3.0
                                        with:
                                          java-version: "21"
                                      - name: build
                                        run: ./gradlew build test
                                """,
                        spec -> spec.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void upgradesMatrixVersionAndRemovesDuplicates() {
        rewriteRun(
                //language=yaml
                yaml(
                        """
                                jobs:
                                  build:
                                    strategy:
                                      matrix:
                                        java-version: [11, 17]
                                    steps:
                                      - name: set-up-jdk
                                        uses: actions/setup-java@v2.3.0
                                        with:
                                          java-version: ${{ matrix.java-version }}
                                """,
                        """
                                jobs:
                                  build:
                                    strategy:
                                      matrix:
                                        java-version: [21]
                                    steps:
                                      - name: set-up-jdk
                                        uses: actions/setup-java@v2.3.0
                                        with:
                                          java-version: ${{ matrix.java-version }}
                                """,
                        spec -> spec.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void upgradeJavaVersionInCompositeAction() {
        rewriteRun(
                //language=yaml
                yaml(
                        """
                                name: Setup
                                description: Composite action
                                runs:
                                  using: composite
                                  steps:
                                    - uses: actions/setup-java@v3
                                      with:
                                        java-version: "11"
                                        distribution: temurin
                                """,
                        """
                                name: Setup
                                description: Composite action
                                runs:
                                  using: composite
                                  steps:
                                    - uses: actions/setup-java@v3
                                      with:
                                        java-version: "21"
                                        distribution: temurin
                                """,
                        spec -> spec.path(".github/actions/setup/action.yml")
                )
        );
    }

    @Nested
    class NoChange {

        @Test
        void preservesMatricesWithCrossAxisRulesAndDynamicVersions() {
            rewriteRun(
                    yaml(
                            """
                                    jobs:
                                      build:
                                        strategy:
                                          matrix:
                                            java: [17, 21]
                                            os: [ubuntu-latest, windows-latest]
                                            exclude:
                                              - java: 17
                                                os: windows-latest
                                        steps:
                                          - uses: actions/setup-java@v4
                                            with:
                                              java-version: ${{ matrix.java }}
                                      dynamic:
                                        strategy:
                                          matrix:
                                            java: [17]
                                        steps:
                                          - uses: actions/setup-java@v4
                                            with:
                                              java-version: ${{ inputs.java || matrix.java }}
                                    """,
                            spec -> spec.path(".github/workflows/ci.yml")
                    )
            );
        }

        @Test
        void doesNotUpdateSameVersion() {
            rewriteRun(
                    //language=yaml
                    yaml(
                            """
                                    jobs:
                                      build:
                                        steps:
                                          - uses: actions/checkout@v2
                                            with:
                                              fetch-depth: 0
                                          - name: set-up-jdk
                                            uses: actions/setup-java@v2.3.0
                                            with:
                                              java-version: "21.0.0"
                                          - name: build
                                            run: ./gradlew build test
                                    """,
                            spec -> spec.path(".github/workflows/ci.yml")
                    )
            );
        }

        @Test
        void doesNotUpdateNewerVersion() {
            rewriteRun(
                    //language=yaml
                    yaml(
                            """
                                    jobs:
                                      build:
                                        steps:
                                          - uses: actions/checkout@v2
                                            with:
                                              fetch-depth: 0
                                          - name: set-up-jdk
                                            uses: actions/setup-java@v2.3.0
                                            with:
                                              java-version: "22.0.0"
                                          - name: build
                                            run: ./gradlew build test
                                    """,
                            spec -> spec.path(".github/workflows/ci.yml")
                    )
            );
        }

        @Test
        void doesNotUpdateGarbageVersion() {
            rewriteRun(
                    //language=yaml
                    yaml(
                            """
                                    jobs:
                                      build:
                                        steps:
                                          - uses: actions/checkout@v2
                                            with:
                                              fetch-depth: 0
                                          - name: set-up-jdk
                                            uses: actions/setup-java@v2.3.0
                                            with:
                                              java-version: "{11}"
                                          - name: build
                                            run: ./gradlew build test
                                    """,
                            spec -> spec.path(".github/workflows/ci.yml")
                    )
            );
        }

        @Test
        void doesNotUpdateVersionInOtherActions() {
            rewriteRun(
                    //language=yaml
                    yaml(
                            """
                                    jobs:
                                      build:
                                        steps:
                                          - name: set-up-example
                                            uses: example/example@v1
                                            with:
                                              java-version: "11"
                                    """,
                            spec -> spec.path(".github/workflows/ci.yml")
                    )
            );
        }
    }
}
