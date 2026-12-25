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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openrewrite.DocumentExample;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.yaml.Assertions.yaml;

class SetupJavaCachingTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new SetupJavaCaching());
    }

    @DocumentExample
    @Test
    void setupJavaCachingInCompositeAction() {
        rewriteRun(
                //language=yaml
                yaml(
                        """
                                name: Build
                                description: Composite action
                                runs:
                                  using: composite
                                  steps:
                                    - uses: actions/setup-java
                                      with:
                                        distribution: 'temurin'
                                        java-version: '11'
                                    - run: ./gradlew build
                                      shell: bash
                                """,
                        """
                                name: Build
                                description: Composite action
                                runs:
                                  using: composite
                                  steps:
                                    - uses: actions/setup-java
                                      with:
                                        distribution: 'temurin'
                                        java-version: '11'
                                        cache: 'gradle'
                                    - run: ./gradlew build
                                      shell: bash
                                """,
                        spec -> spec.path(".github/actions/build/action.yml")
                )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "./gradlew build -> gradle",
            "./mvnw install -> maven"
    })
    void setupJavaCachingGradle(String buildTool) {
        rewriteRun(
                //language=yaml
                yaml("""
                        jobs:
                          build:
                            steps:
                              - uses: actions/checkout
                              - uses: actions/setup-java
                                with:
                                  distribution: 'temurin'
                                  java-version: '11'
                              - run: %s
                              - name: setup-cache
                                uses: actions/cache@v2.1.6
                                with:
                                  path: '~/.gradle/caches'
                        """.formatted(buildTool.split("->")[0].trim()),
                        """
                                jobs:
                                  build:
                                    steps:
                                      - uses: actions/checkout
                                      - uses: actions/setup-java
                                        with:
                                          distribution: 'temurin'
                                          java-version: '11'
                                          cache: '%s'
                                      - run: %s
                                """.formatted(
                                buildTool.split("->")[1].trim(),
                                buildTool.split("->")[0].trim()
                        ),
                        spec -> spec.path(".github/workflows/ci.yml")
                )
        );
    }
}
