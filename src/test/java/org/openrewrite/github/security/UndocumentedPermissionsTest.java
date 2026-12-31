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
import org.openrewrite.DocumentExample;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.yaml.Assertions.yaml;

class UndocumentedPermissionsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new UndocumentedPermissions());
    }

    @DocumentExample
    @Test
    void shouldFlagUndocumentedWorkflowPermissions() {
        rewriteRun(
          yaml(
            """
              name: Test Workflow
              on: push
              permissions:
                contents: write
                packages: read
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
              """,
            """
              name: Test Workflow
              on: push
              ~~(No comment says why this workflow needs `contents: write`, `packages: read`. Add one.)~~>permissions:
                contents: write
                packages: read
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldFlagUndocumentedJobPermissions() {
        rewriteRun(
          yaml(
            """
              name: Test Workflow
              on: push
              jobs:
                test:
                  runs-on: ubuntu-latest
                  permissions:
                    contents: write
                  steps:
                    - uses: actions/checkout@v4
              """,
            """
              name: Test Workflow
              on: push
              jobs:
                test:
                  runs-on: ubuntu-latest
                  ~~(No comment says why this job needs `contents: write`. Add one.)~~>permissions:
                    contents: write
                  steps:
                    - uses: actions/checkout@v4
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldFlagMultipleUndocumentedPermissions() {
        rewriteRun(
          yaml(
            """
              name: Test Workflow
              on: push
              permissions:
                contents: write
              jobs:
                test:
                  runs-on: ubuntu-latest
                  permissions:
                    packages: read
                  steps:
                    - uses: actions/checkout@v4
                deploy:
                  runs-on: ubuntu-latest
                  # This job needs write access for deployment
                  permissions:
                    contents: write
                  steps:
                    - uses: actions/checkout@v4
              """,
            """
              name: Test Workflow
              on: push
              ~~(No comment says why this workflow needs `contents: write`. Add one.)~~>permissions:
                contents: write
              jobs:
                test:
                  runs-on: ubuntu-latest
                  ~~(No comment says why this job needs `packages: read`. Add one.)~~>permissions:
                    packages: read
                  steps:
                    - uses: actions/checkout@v4
                deploy:
                  runs-on: ubuntu-latest
                  # This job needs write access for deployment
                  permissions:
                    contents: write
                  steps:
                    - uses: actions/checkout@v4
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldFlagWhenOnePermissionHasNoComment() {
        rewriteRun(
          yaml(
            """
              on: push
              permissions:
                contents: write  # Needed to create releases
                packages: read
                issues: write
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
              """,
            """
              on: push
              ~~(No comment says why this workflow needs `packages: read`, `issues: write`. Add one.)~~>permissions:
                contents: write  # Needed to create releases
                packages: read
                issues: write
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldNotTakeTheCommentOfThePreviousLine() {
        rewriteRun(
          yaml(
            """
              on: push # Every branch
              permissions:
                contents: write
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
              """,
            """
              on: push # Every branch
              ~~(No comment says why this workflow needs `contents: write`. Add one.)~~>permissions:
                contents: write
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v4
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Nested
    class NoChange {

        @Test
        void shouldNotFlagDocumentedPermissions() {
            rewriteRun(
              yaml(
                """
                  name: Test Workflow
                  on: push
                  # Required to publish packages to GitHub Packages
                  permissions:
                    contents: write
                    packages: read
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      steps:
                        - uses: actions/checkout@v4
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagDocumentedJobPermissions() {
            rewriteRun(
              yaml(
                """
                  name: Test Workflow
                  on: push
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      # Needed to write test results
                      permissions:
                        contents: write
                      steps:
                        - uses: actions/checkout@v4
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagNonPermissionsFields() {
            rewriteRun(
              yaml(
                """
                  name: Test Workflow
                  on: push
                  env:
                    SOME_VAR: value
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      steps:
                        - uses: actions/checkout@v4
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldIgnorePermissionsInNonWorkflowFiles() {
            rewriteRun(
              yaml(
                """
                  some_config:
                    permissions:
                      read: true
                  """,
                sourceSpecs -> sourceSpecs.path("config.yml")
              )
            );
        }

        @Test
        void shouldNotFlagPermissionsWithTheirOwnComments() {
            rewriteRun(
              yaml(
                """
                  on: push
                  permissions:
                    contents: write  # Needed to create releases
                    # Needed to read existing package metadata
                    packages: read
                    issues: write    # Needed to create issue comments
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      steps:
                        - uses: actions/checkout@v4
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagCommentOnThePermissionsLine() {
            rewriteRun(
              yaml(
                """
                  on: push
                  permissions: # Needed to create releases
                    contents: write
                    packages: read
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      steps:
                        - uses: actions/checkout@v4
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagPermissionsThatNeedNoExplanation() {
            rewriteRun(
              yaml(
                """
                  on: push
                  permissions: {}
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      permissions:
                        contents: read
                        packages: none
                      steps:
                        - uses: actions/checkout@v4
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagInputNamedPermissions() {
            rewriteRun(
              yaml(
                """
                  on:
                    workflow_call:
                      inputs:
                        permissions:
                          type: string
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      steps:
                        - uses: actions/checkout@v4
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }
    }
}
