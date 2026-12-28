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
import org.junit.jupiter.params.provider.ValueSource;
import org.openrewrite.DocumentExample;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.yaml.Assertions.yaml;

class TemplateInjectionTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new TemplateInjection());
    }

    @DocumentExample
    @Test
    void shouldFlagPullRequestTitleInjection() {
        rewriteRun(
          yaml(
            """
              name: Test Workflow
              on: pull_request_target
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - run: 'echo "PR Title: ${{ github.event.pull_request.title }}"'
              """,
            """
              name: Test Workflow
              on: pull_request_target
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - ~~(`github.event.pull_request.title` comes from the user and is pasted into this command, so it can run arbitrary code. Pass it through an environment variable instead.)~~>run: 'echo "PR Title: ${{ github.event.pull_request.title }}"'
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldFlagPullRequestBodyInjection() {
        rewriteRun(
          yaml(
            """
              name: Test Workflow
              on: pull_request_target
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - run: |
                        echo "PR Body:"
                        echo "${{ github.event.pull_request.body }}"
              """,
            """
              name: Test Workflow
              on: pull_request_target
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - ~~(`github.event.pull_request.body` comes from the user and is pasted into this command, so it can run arbitrary code. Pass it through an environment variable instead.)~~>run: |
                        echo "PR Body:"
                        echo "${{ github.event.pull_request.body }}"
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldFlagIssueCommentInjection() {
        rewriteRun(
          yaml(
            """
              name: Issue Comment
              on: issue_comment
              jobs:
                respond:
                  runs-on: ubuntu-latest
                  steps:
                    - run: 'echo "Comment: ${{ github.event.comment.body }}"'
              """,
            """
              name: Issue Comment
              on: issue_comment
              jobs:
                respond:
                  runs-on: ubuntu-latest
                  steps:
                    - ~~(`github.event.comment.body` comes from the user and is pasted into this command, so it can run arbitrary code. Pass it through an environment variable instead.)~~>run: 'echo "Comment: ${{ github.event.comment.body }}"'
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldFlagActionScriptInjection() {
        rewriteRun(
          yaml(
            """
              name: Script Injection
              on: pull_request
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: actions/github-script@v6
                      with:
                        script: |
                          const title = "${{ github.event.pull_request.title }}";
                          console.log(title);
              """,
            """
              name: Script Injection
              on: pull_request
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - ~~(This action runs its `script` input as code, and a value that a user may control is expanded into it. Pass that value through an environment variable instead.)~~>uses: actions/github-script@v6
                      with:
                        ~~(`github.event.pull_request.title` comes from the user and is pasted into this script, so it can run arbitrary code. Pass it through an environment variable instead.)~~>script: |
                          const title = "${{ github.event.pull_request.title }}";
                          console.log(title);
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldFlagHeadRefInjection() {
        rewriteRun(
          yaml(
            """
              name: Branch Injection
              on: pull_request
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - run: 'git checkout ${{ github.head_ref }}'
              """,
            """
              name: Branch Injection
              on: pull_request
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - ~~(`github.head_ref` comes from the user and is pasted into this command, so it can run arbitrary code. Pass it through an environment variable instead.)~~>run: 'git checkout ${{ github.head_ref }}'
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldFlagStepsOutputInjection() {
        rewriteRun(
          yaml(
            """
              name: Steps Output
              on: pull_request
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - id: user-input
                      run: 'echo "title=${{ github.event.pull_request.title }}" >> $GITHUB_OUTPUT'
                    - run: 'echo "Title from step: ${{ steps.user-input.outputs.title }}"'
              """,
            """
              name: Steps Output
              on: pull_request
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - id: user-input
                      ~~(`github.event.pull_request.title` comes from the user and is pasted into this command, so it can run arbitrary code. Pass it through an environment variable instead.)~~>run: 'echo "title=${{ github.event.pull_request.title }}" >> $GITHUB_OUTPUT'
                    - ~~(`steps.user-input.outputs.title` is pasted into this command. If it can hold user input, that input can run arbitrary code. Pass it through an environment variable instead.)~~>run: 'echo "Title from step: ${{ steps.user-input.outputs.title }}"'
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void shouldFlagComplexExpressionInjection() {
        rewriteRun(
          yaml(
            """
              name: Complex Expression
              on: pull_request
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - run: 'echo "Processing: ${{ contains(github.event.pull_request.title, ''test'') }}"'
              """,
            """
              name: Complex Expression
              on: pull_request
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - ~~(This command uses user-controlled input inside an expression. If the result contains that input, it can run arbitrary code. Pass it through an environment variable instead.)~~>run: 'echo "Processing: ${{ contains(github.event.pull_request.title, ''test'') }}"'
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Test
    void flagsTemplateInjectionInCompositeAction() {
        rewriteRun(
          yaml(
            """
              name: Setup
              description: Composite action
              runs:
                using: composite
                steps:
                  - run: 'echo "PR Title: ${{ github.event.pull_request.title }}"'
                    shell: bash
              """,
            """
              name: Setup
              description: Composite action
              runs:
                using: composite
                steps:
                  - ~~(`github.event.pull_request.title` comes from the user and is pasted into this command, so it can run arbitrary code. Pass it through an environment variable instead.)~~>run: 'echo "PR Title: ${{ github.event.pull_request.title }}"'
                    shell: bash
              """,
            spec -> spec.path(".github/actions/setup/action.yml")
          )
        );
    }

    @Test
    void shouldFlagInputOtherThanScript() {
        rewriteRun(
          yaml(
            """
              on: pull_request
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - uses: cardinalby/js-eval-action@v1
                      env:
                        title: ${{ github.event.pull_request.title }}
                      with:
                        expression: "'${{ github.event.pull_request.title }}'.length"
              """,
            """
              on: pull_request
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - ~~(This action runs its `expression` input as code, and a value that a user may control is expanded into it. Pass that value through an environment variable instead.)~~>uses: cardinalby/js-eval-action@v1
                      env:
                        title: ${{ github.event.pull_request.title }}
                      with:
                        expression: "'${{ github.event.pull_request.title }}'.length"
              """,
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
      "github.head_ref",
      "github.event.answer.body",
      "github.event.changes.body.from",
      "github.event.changes.head.ref.from",
      "github.event.changes.title.from",
      "github.event.comment.body",
      "github.event.commits[0].author.email",
      "github.event.commits[0].author.name",
      "github.event.commits[1].message",
      "github.event.commits[1].committer.email",
      "github.event.commits[1].committer.name",
      "github.event.commits.*.message",
      "github.event.discussion.body",
      "github.event.discussion.title",
      "github.event.head_commit.author.email",
      "github.event.head_commit.author.name",
      "github.event.head_commit.committer.email",
      "github.event.head_commit.committer.name",
      "github.event.head_commit.message",
      "github.event.issue.body",
      "github.event.issue.title",
      "github.event.merge_group.head_commit.author.name",
      "github.event.merge_group.head_commit.message",
      "github.event.merge_group.head_ref",
      "github.event.pages[0].page_name",
      "github.event.pages.*.page_name",
      "github.event.pages[0].title",
      "github.event.pull_request.base.ref",
      "github.event.pull_request.body",
      "github.event.pull_request.head.label",
      "github.event.pull_request.head.ref",
      "github.event.pull_request.head.repo.default_branch",
      "github.event.pull_request.head.repo.description",
      "github.event.pull_request.head.repo.homepage",
      "github.event.pull_request.title",
      "github.event.review.body",
      "github.event.workflow.path",
      "github.event.workflow_run.display_title",
      "github.event.workflow_run.head_branch",
      "github.event.workflow_run.head_commit.author.email",
      "github.event.workflow_run.head_commit.author.name",
      "github.event.workflow_run.head_commit.committer.email",
      "github.event.workflow_run.head_commit.committer.name",
      "github.event.workflow_run.head_commit.message",
      "github.event.workflow_run.head_repository.description",
      "github.event.workflow_run.path",
      "github.event.workflow_run.pull_requests[0].head.ref"
    })
    void shouldFlagEveryContextThatUsersControl(String context) {
        rewriteRun(
          yaml(
            """
              on: push
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - run: echo "${{ %s }}"
              """.formatted(context),
            """
              on: push
              jobs:
                test:
                  runs-on: ubuntu-latest
                  steps:
                    - ~~(`%s` comes from the user and is pasted into this command, so it can run arbitrary code. Pass it through an environment variable instead.)~~>run: echo "${{ %s }}"
              """.formatted(context, context),
            sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
          )
        );
    }

    @Nested
    class NoChange {

        @Test
        void shouldNotFlagSafeContexts() {
            rewriteRun(
              yaml(
                """
                  name: Safe Contexts
                  on: push
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      steps:
                        - run: 'echo "SHA: ${{ github.sha }}"'
                        - run: 'echo "Ref: ${{ github.ref }}"'
                        - run: 'echo "Repository: ${{ github.repository }}"'
                        - run: 'echo "Actor: ${{ github.actor }}"'
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagSecretsAndVars() {
            rewriteRun(
              yaml(
                """
                  name: Secrets and Vars
                  on: push
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      steps:
                        - run: 'echo "Secret: ${{ secrets.MY_SECRET }}"'
                        - run: 'echo "Var: ${{ vars.MY_VAR }}"'
                        - run: 'echo "Input: ${{ inputs.version }}"'
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagSafeEnvironmentVariableUsage() {
            rewriteRun(
              yaml(
                """
                  name: Safe Env Usage
                  on: pull_request
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      env:
                        PR_TITLE: ${{ github.event.pull_request.title }}
                      steps:
                        - run: 'echo "Title: $PR_TITLE"'
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldIgnoreNonWorkflowFiles() {
            rewriteRun(
              yaml(
                """
                  version: '3.8'
                  services:
                    app:
                      command: 'echo "${{ github.event.pull_request.title }}"'
                  """,
                sourceSpecs -> sourceSpecs.path("docker-compose.yml")
              )
            );
        }

        @Test
        void shouldNotFlagScriptActionsWithoutUserInput() {
            rewriteRun(
              yaml(
                """
                  on: pull_request
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      steps:
                        - uses: actions/github-script@v7
                          env:
                            TITLE: ${{ github.event.pull_request.title }}
                          with:
                            script: console.log(process.env.TITLE)
                        - uses: actions/github-script@v7
                          with:
                            script: |
                              console.log("${{ github.sha }}");
                        - uses: cardinalby/js-eval-action@v1
                          with:
                            expression: 1 + 1
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }

        @Test
        void shouldNotFlagEventPropertiesWithFixedFormat() {
            rewriteRun(
              yaml(
                """
                  on: [pull_request, workflow_run]
                  jobs:
                    test:
                      runs-on: ubuntu-latest
                      steps:
                        - run: echo "${{ github.event.pull_request.number }} ${{ github.event.pull_request.head.sha }}"
                        - run: echo "${{ github.event.pull_request.head.repo.full_name }} ${{ github.event.pull_request.user.login }}"
                        - run: echo "${{ github.event.workflow_run.id }} ${{ github.event.workflow_run.head_sha }}"
                        - run: echo "${{ github.event.workflow_run.conclusion }} ${{ github.event.head_commit.id }}"
                        - run: echo "${{ github.event.comment.id }} ${{ github.event.issue.number }} ${{ github.event.commits[0].id }}"
                  """,
                sourceSpecs -> sourceSpecs.path(".github/workflows/test.yml")
              )
            );
        }
    }
}
