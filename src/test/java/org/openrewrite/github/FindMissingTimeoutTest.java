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

class FindMissingTimeoutTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new FindMissingTimeout());
    }

    @DocumentExample
    @Test
    void findMissingTimeout() {
        rewriteRun(
          //language=yaml
          yaml(
            """
              jobs:
                build:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v2
                    - name: Run a one-line script
                      run: echo Hello, world!
              """,
            """
              jobs:
                ~~(This job has no timeout. Set `timeout-minutes` so that it can't hang.)~~>build:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v2
                    - name: Run a one-line script
                      run: echo Hello, world!
              """,
            spec -> spec.path(".github/workflows/build.yml")
          )
        );
    }

    @Test
    void siblingJobHasTimeout() {
        rewriteRun(
          //language=yaml
          yaml(
            """
              jobs:
                build:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v2
                    - name: Run a one-line script
                      run: echo Hello, world!
                package:
                  runs-on: ubuntu-latest
                  timeout-minutes: 10
                  steps:
                    - uses: actions/checkout@v2
                    - name: Run a one-line script
                      run: echo Hello, world!
              """,
            """
              jobs:
                ~~(This job has no timeout. Set `timeout-minutes` so that it can't hang.)~~>build:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v2
                    - name: Run a one-line script
                      run: echo Hello, world!
                package:
                  runs-on: ubuntu-latest
                  timeout-minutes: 10
                  steps:
                    - uses: actions/checkout@v2
                    - name: Run a one-line script
                      run: echo Hello, world!
              """,
            spec -> spec.path(".github/workflows/build.yml")
          )
        );
    }

    @Test
    void oneStepHasTimeout() {
        rewriteRun(
          yaml(
            """
              jobs:
                build:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v2
                      timeout-minutes: 10
                    - name: Run a one-line script
                      run: echo Hello, world!
              """,
            """
              jobs:
                ~~(This job has no timeout. Set `timeout-minutes` so that it can't hang.)~~>build:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/checkout@v2
                      timeout-minutes: 10
                    - name: Run a one-line script
                      run: echo Hello, world!
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/build.yml")
          )
        );
    }

    @Test
    void timeoutBelongsToSomethingElse() {
        rewriteRun(
          yaml(
            """
              jobs:
                build:
                  runs-on: ubuntu-latest
                  strategy:
                    matrix:
                      timeout-minutes: [5, 10]
                  steps:
                    - uses: my-org/wait-for-deployment@v1
                      with:
                        timeout-minutes: 10
              """,
            """
              jobs:
                ~~(This job has no timeout. Set `timeout-minutes` so that it can't hang.)~~>build:
                  runs-on: ubuntu-latest
                  strategy:
                    matrix:
                      timeout-minutes: [5, 10]
                  steps:
                    - uses: my-org/wait-for-deployment@v1
                      with:
                        timeout-minutes: 10
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/build.yml")
          )
        );
    }

    @Nested
    class NoChange {

        @Test
        void jobHasTimeout() {
            rewriteRun(
              //language=yaml
              yaml(
                """
                  jobs:
                    build:
                      runs-on: ubuntu-latest
                      timeout-minutes: 10
                      steps:
                        - uses: actions/checkout@v2
                        - name: Run a one-line script
                          run: echo Hello, world!
                  """,
                spec -> spec.path(".github/workflows/build.yml")
              )
            );
        }

        @Test
        void everyStepHasTimeout() {
            rewriteRun(
              yaml(
                """
                  jobs:
                    build:
                      runs-on: ubuntu-latest
                      steps:
                        - uses: actions/checkout@v2
                          timeout-minutes: 10
                        - name: Run a one-line script
                          run: echo Hello, world!
                          timeout-minutes: 5
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/build.yml")
              )
            );
        }

        @Test
        void jobCallsReusableWorkflow() {
            rewriteRun(
              //language=yaml
              yaml(
                """
                  on: push
                  jobs:
                    build:
                      uses: my-org/workflows/.github/workflows/build.yml@v1
                      with:
                        java-version: 21
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/build.yml")
              )
            );
        }
    }
}
