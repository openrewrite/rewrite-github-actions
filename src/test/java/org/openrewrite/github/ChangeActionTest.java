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
import org.openrewrite.DocumentExample;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.yaml.Assertions.yaml;

class ChangeActionTest implements RewriteTest {
    @DocumentExample
    @Test
    void changeActionInSteps() {
        rewriteRun(
                spec -> spec.recipe(new ChangeAction(
                        "gradle/wrapper-validation-action",
                        null,
                        "gradle/actions/wrapper-validation",
                        "v3")),
                //language=yaml
                yaml(
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - name: Checkout
                                        uses: actions/checkout@v4
                                      - name: Validate wrapper
                                        uses: gradle/wrapper-validation-action@v2
                                """,
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - name: Checkout
                                        uses: actions/checkout@v4
                                      - name: Validate wrapper
                                        uses: gradle/actions/wrapper-validation@v3
                                """,
                        source -> source.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void changeActionInJob() {
        rewriteRun(
                spec -> spec.recipe(new ChangeAction(
                        "gradle/wrapper-validation-action",
                        null,
                        "gradle/actions/wrapper-validation",
                        "main")),
                //language=yaml
                yaml(
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    uses: gradle/wrapper-validation-action@v2
                                """,
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    uses: gradle/actions/wrapper-validation@main
                                """,
                        source -> source.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void changeActionInCompositeActionDefinition() {
        rewriteRun(
                spec -> spec.recipe(new ChangeAction(
                        "gradle/wrapper-validation-action",
                        null,
                        "gradle/actions/wrapper-validation",
                        "v3")),
                //language=yaml
                yaml(
                        """
                                name: Composite
                                runs:
                                  using: composite
                                  steps:
                                    - name: Validate wrapper
                                      uses: gradle/wrapper-validation-action@v2
                                      shell: bash
                                """,
                        """
                                name: Composite
                                runs:
                                  using: composite
                                  steps:
                                    - name: Validate wrapper
                                      uses: gradle/actions/wrapper-validation@v3
                                      shell: bash
                                """,
                        source -> source.path(".github/actions/validate/action.yml")
                )
        );
    }

    @Test
    void changeActionAndPreserveExistingRef() {
        rewriteRun(
                spec -> spec.recipe(new ChangeAction(
                        "gradle/wrapper-validation-action",
                        null,
                        "gradle/actions/wrapper-validation",
                        null)),
                //language=yaml
                yaml(
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/wrapper-validation-action@v2 # v2
                                        with:
                                          path: ~/.gradle/caches
                                      - uses: gradle/wrapper-validation-action@main
                                      - uses: gradle/wrapper-validation-action@8ade135a41bc03ea155e62e844d188df1ea18608
                                """,
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/actions/wrapper-validation@v2 # v2
                                        with:
                                          path: ~/.gradle/caches
                                      - uses: gradle/actions/wrapper-validation@main
                                      - uses: gradle/actions/wrapper-validation@8ade135a41bc03ea155e62e844d188df1ea18608
                                """,
                        source -> source.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void changeActionAndPreserveRefFromYaml() {
        rewriteRun(
                spec -> spec.recipeFromYaml("""
                        type: specs.openrewrite.org/v1beta/recipe
                        name: org.example.RenameAction
                        displayName: Rename action
                        description: Rename an action while preserving its ref.
                        recipeList:
                          - org.openrewrite.github.ChangeAction:
                              oldAction: gradle/wrapper-validation-action
                              newAction: gradle/actions/wrapper-validation
                        """, "org.example.RenameAction"),
                //language=yaml
                yaml(
                        """
                                runs:
                                  using: composite
                                  steps:
                                    - uses: gradle/wrapper-validation-action@v2
                                      shell: bash
                                """,
                        """
                                runs:
                                  using: composite
                                  steps:
                                    - uses: gradle/actions/wrapper-validation@v2
                                      shell: bash
                                """,
                        source -> source.path(".github/actions/validate/action.yml")
                )
        );
    }

    @Test
    void setupGradleYamlRecipe() {
        rewriteRun(
                spec -> spec.recipeFromResources("org.openrewrite.github.gradle.RenameGradleBuildActionToSetupGradle"),
                //language=yaml
                yaml(
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - name: Checkout
                                        uses: actions/checkout@v4
                                      - uses: gradle/gradle-build-action@v3
                                """,
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - name: Checkout
                                        uses: actions/checkout@v4
                                      - uses: gradle/actions/setup-gradle@v6
                                """,
                        source -> source.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void emptyOldShaLeavesShaPinnedActionUntouched() {
        rewriteRun(
                spec -> spec.recipe(new ChangeAction(
                        "gradle/wrapper-validation-action",
                        "",
                        "gradle/actions/wrapper-validation",
                        "v3")),
                //language=yaml
                yaml(
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/wrapper-validation-action@8ade135a41bc03ea155e62e844d188df1ea18608
                                """,
                        source -> source.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void emptyOldShaStillRenamesTagPinnedAction() {
        rewriteRun(
                spec -> spec.recipe(new ChangeAction(
                        "gradle/wrapper-validation-action",
                        "",
                        "gradle/actions/wrapper-validation",
                        "v3")),
                //language=yaml
                yaml(
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/wrapper-validation-action@v2
                                """,
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/actions/wrapper-validation@v3
                                """,
                        source -> source.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void emptyOldShaIsPerEntry() {
        rewriteRun(
                spec -> spec.recipe(new ChangeAction(
                        "gradle/wrapper-validation-action",
                        "",
                        "gradle/actions/wrapper-validation",
                        "v3")),
                //language=yaml
                yaml(
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/wrapper-validation-action@8ade135a41bc03ea155e62e844d188df1ea18608
                                      - uses: gradle/wrapper-validation-action@v2
                                """,
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/wrapper-validation-action@8ade135a41bc03ea155e62e844d188df1ea18608
                                      - uses: gradle/actions/wrapper-validation@v3
                                """,
                        source -> source.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void specificOldShaChangesOnlyMatchingPin() {
        rewriteRun(
                spec -> spec.recipe(new ChangeAction(
                        "gradle/wrapper-validation-action",
                        "8ade135a41bc03ea155e62e844d188df1ea18608",
                        "gradle/actions/wrapper-validation",
                        "v3")),
                //language=yaml
                yaml(
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/wrapper-validation-action@8ade135a41bc03ea155e62e844d188df1ea18608
                                      - uses: gradle/wrapper-validation-action@b4ffde65f46336ab88eb53be808477a3936bae11
                                      - uses: gradle/wrapper-validation-action@v2
                                """,
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/actions/wrapper-validation@v3
                                      - uses: gradle/wrapper-validation-action@b4ffde65f46336ab88eb53be808477a3936bae11
                                      - uses: gradle/wrapper-validation-action@v2
                                """,
                        source -> source.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void nullOldShaStillRewritesShaPinnedAction() {
        rewriteRun(
                spec -> spec.recipe(new ChangeAction(
                        "gradle/wrapper-validation-action",
                        null,
                        "gradle/actions/wrapper-validation",
                        "v3")),
                //language=yaml
                yaml(
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/wrapper-validation-action@8ade135a41bc03ea155e62e844d188df1ea18608
                                """,
                        """
                                jobs:
                                  deploy:
                                    runs-on: ubuntu-latest
                                    steps:
                                      - uses: gradle/actions/wrapper-validation@v3
                                """,
                        source -> source.path(".github/workflows/ci.yml")
                )
        );
    }
}
