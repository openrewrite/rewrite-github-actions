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

import java.util.List;

import static org.openrewrite.yaml.Assertions.yaml;

class ReplaceRunnersTest implements RewriteTest {

    @DocumentExample
    @Test
    void replaceRunners() {
        rewriteRun(
                spec -> spec.recipe(new ReplaceRunners(
                        "build",
                        List.of("ubuntu-latest", "MyRunner")
                )),
                //language=yaml
                yaml(
                        """
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                  other:
                                    runs-on: ubuntu-latest
                                """,
                        """
                                jobs:
                                  build:
                                    runs-on: [ubuntu-latest, MyRunner]
                                  other:
                                    runs-on: ubuntu-latest
                                """,
                        spec -> spec.path(".github/workflows/ci.yml")
                )
        );
    }


    @Test
    void dontReplaceRunnersWithInvalidJob() {
        rewriteRun(
                spec -> spec.recipe(new
                        ReplaceRunners(
                        "SomeOtherJob",
                        List.of("ubuntu-latest", "MyRunner")
                )),
                //language=yaml
                yaml(
                        """
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                  other:
                                    runs-on: ubuntu-latest
                                """,
                        spec -> spec.path(".github/workflows/ci.yml")
                )
        );
    }

    @Test
    void replaceRunnersForEveryJob() {
        rewriteRun(
                spec -> spec.recipe(new ReplaceRunners(
                        "*",
                        List.of("ubuntu-latest", "mac", "windows")
                )),
                //language=yaml
                yaml(
                        """
                                jobs:
                                  build:
                                    runs-on: ubuntu-latest
                                  other:
                                    runs-on: ubuntu-latest
                                """,
                        """
                                jobs:
                                  build:
                                    runs-on: [ubuntu-latest, mac, windows]
                                  other:
                                    runs-on: [ubuntu-latest, mac, windows]
                                """,
                        spec -> spec.path(".github/workflows/ci.yml")
                )
        );
    }
}
