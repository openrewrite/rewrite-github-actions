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

class HardcodedCredentialsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new HardcodedCredentials());
    }

    @DocumentExample
    @Test
    void shouldDetectHardcodedContainerPassword() {
        rewriteRun(
          yaml(
            """
              on: push
              jobs:
                test:
                  runs-on: ubuntu-latest
                  container:
                    image: my-registry/image:latest
                    credentials:
                      username: user
                      password: hardcoded-password
                  steps:
                    - run: echo "test"
              """,
            """
              on: push
              jobs:
                test:
                  runs-on: ubuntu-latest
                  container:
                    image: my-registry/image:latest
                    credentials:
                      username: user
                      ~~(This password is hardcoded in the workflow. Read it from a secret, such as `${{ secrets.REGISTRY_PASSWORD }}`.)~~>password: hardcoded-password
                  steps:
                    - run: echo "test"
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldDetectHardcodedServicePassword() {
        rewriteRun(
          yaml(
            """
              on: push
              jobs:
                test:
                  runs-on: ubuntu-latest
                  services:
                    redis:
                      image: redis:latest
                      credentials:
                        username: redis-user
                        password: my-secret-password
                  steps:
                    - run: echo "test"
              """,
            """
              on: push
              jobs:
                test:
                  runs-on: ubuntu-latest
                  services:
                    redis:
                      image: redis:latest
                      credentials:
                        username: redis-user
                        ~~(This password is hardcoded in the workflow. Read it from a secret, such as `${{ secrets.REGISTRY_PASSWORD }}`.)~~>password: my-secret-password
                  steps:
                    - run: echo "test"
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldDetectMultipleHardcodedPasswords() {
        rewriteRun(
          yaml(
            """
              on: push
              jobs:
                test:
                  runs-on: ubuntu-latest
                  container:
                    image: my-registry/image:latest
                    credentials:
                      username: user
                      password: hardcoded1
                  services:
                    redis:
                      image: redis:latest
                      credentials:
                        username: redis-user
                        password: hardcoded2
                    postgres:
                      image: postgres:latest
                      credentials:
                        username: pg-user
                        password: hardcoded3
                  steps:
                    - run: echo "test"
              """,
            """
              on: push
              jobs:
                test:
                  runs-on: ubuntu-latest
                  container:
                    image: my-registry/image:latest
                    credentials:
                      username: user
                      ~~(This password is hardcoded in the workflow. Read it from a secret, such as `${{ secrets.REGISTRY_PASSWORD }}`.)~~>password: hardcoded1
                  services:
                    redis:
                      image: redis:latest
                      credentials:
                        username: redis-user
                        ~~(This password is hardcoded in the workflow. Read it from a secret, such as `${{ secrets.REGISTRY_PASSWORD }}`.)~~>password: hardcoded2
                    postgres:
                      image: postgres:latest
                      credentials:
                        username: pg-user
                        ~~(This password is hardcoded in the workflow. Read it from a secret, such as `${{ secrets.REGISTRY_PASSWORD }}`.)~~>password: hardcoded3
                  steps:
                    - run: echo "test"
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldDetectPartlyHardcodedPassword() {
        rewriteRun(
          yaml(
            """
              on: push
              jobs:
                test:
                  runs-on: ubuntu-latest
                  container:
                    image: my-registry/image:latest
                    credentials:
                      username: user
                      password: hunter2-${{ github.run_id }}
                  services:
                    redis:
                      image: redis:latest
                      credentials:
                        username: redis-user
                        password: ${{ secrets.REDIS_PASSWORD }}hunter2
                  steps:
                    - run: echo "test"
              """,
            """
              on: push
              jobs:
                test:
                  runs-on: ubuntu-latest
                  container:
                    image: my-registry/image:latest
                    credentials:
                      username: user
                      ~~(Part of this password is hardcoded in the workflow. Read all of it from a secret, such as `${{ secrets.REGISTRY_PASSWORD }}`.)~~>password: hunter2-${{ github.run_id }}
                  services:
                    redis:
                      image: redis:latest
                      credentials:
                        username: redis-user
                        ~~(Part of this password is hardcoded in the workflow. Read all of it from a secret, such as `${{ secrets.REGISTRY_PASSWORD }}`.)~~>password: ${{ secrets.REDIS_PASSWORD }}hunter2
                  steps:
                    - run: echo "test"
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Nested
    class NoChange {

        @Test
        void shouldNotFlagValidSecretUsage() {
            rewriteRun(
              yaml(
                """
                  on: push
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      container:
                        image: my-registry/image:latest
                        credentials:
                          username: ${{ secrets.REGISTRY_USERNAME }}
                          password: ${{ secrets.REGISTRY_PASSWORD }}
                      steps:
                        - run: echo "test"
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagEnvironmentVariableUsage() {
            rewriteRun(
              yaml(
                """
                  on: push
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      services:
                        database:
                          image: postgres:latest
                          credentials:
                            username: ${{ env.DB_USER }}
                            password: ${{ env.DB_PASSWORD }}
                      steps:
                        - run: echo "test"
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagInputUsage() {
            rewriteRun(
              yaml(
                """
                  on:
                    workflow_call:
                      inputs:
                        registry_password:
                          type: string
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      container:
                        image: my-registry/image:latest
                        credentials:
                          username: user
                          password: ${{ inputs.registry_password }}
                      steps:
                        - run: echo "test"
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagPasswordsOutsideCredentialsContext() {
            rewriteRun(
              yaml(
                """
                  on: push
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      env:
                        PASSWORD: hardcoded-but-not-in-credentials
                      steps:
                        - run: echo "test"
                          env:
                            PASSWORD: also-hardcoded-but-not-credentials
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagPasswordKeysOutsideContainerCredentials() {
            rewriteRun(
              yaml(
                """
                  on: push
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      services:
                        database:
                          image: postgres:latest
                          env:
                            password: postgres
                      strategy:
                        matrix:
                          include:
                            - user: admin
                              password: admin
                      steps:
                        - uses: my-org/start-database@v1
                          with:
                            password: postgres
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagPasswordsWithoutHardcodedText() {
            rewriteRun(
              yaml(
                """
                  on: push
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      container:
                        image: my-registry/image:latest
                        credentials:
                          username: user
                          password: ${{ secrets.TOKEN_NAME }}:${{ secrets.TOKEN }}
                      services:
                        redis:
                          image: redis:latest
                          credentials:
                            username: redis-user
                            password: >-
                              ${{
                                secrets.REDIS_PASSWORD
                              }}
                      steps:
                        - run: echo "test"
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }
    }
}
