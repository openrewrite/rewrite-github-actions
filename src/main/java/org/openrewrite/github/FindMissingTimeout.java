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

import lombok.Getter;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.yaml.JsonPathMatcher;
import org.openrewrite.yaml.YamlIsoVisitor;
import org.openrewrite.yaml.tree.Yaml;

public class FindMissingTimeout extends Recipe {
    @Getter
    final String displayName = "Find jobs missing timeout";

    @Getter
    final String description = "Find GitHub Actions jobs missing a timeout.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new IsGitHubActionsWorkflow(), new YamlIsoVisitor<ExecutionContext>() {
            @Override
            public Yaml.Mapping.Entry visitMappingEntry(Yaml.Mapping.Entry entry, ExecutionContext ctx) {
                Yaml.Mapping.Entry job = super.visitMappingEntry(entry, ctx);
                if (new JsonPathMatcher("$.jobs.*").matches(getCursor()) &&
                        !hasKey(job.getValue(), "timeout-minutes") &&
                        !callsReusableWorkflow(job) &&
                        !everyStepHasTimeout(job)) {
                    return SearchResult.found(job, "This job has no timeout. Set `timeout-minutes` so that it can't hang.");
                }
                return job;
            }

            // GitHub doesn't allow `timeout-minutes` on such a job
            private boolean callsReusableWorkflow(Yaml.Mapping.Entry job) {
                return hasKey(job.getValue(), "uses");
            }

            private boolean everyStepHasTimeout(Yaml.Mapping.Entry job) {
                return job.getValue() instanceof Yaml.Mapping &&
                        ((Yaml.Mapping) job.getValue()).getEntries().stream()
                                .anyMatch(entry -> "steps".equals(entry.getKey().getValue()) &&
                                        entry.getValue() instanceof Yaml.Sequence &&
                                        ((Yaml.Sequence) entry.getValue()).getEntries().stream()
                                                .allMatch(step -> hasKey(step.getBlock(), "timeout-minutes")));
            }

            private boolean hasKey(Yaml.Block block, String key) {
                return block instanceof Yaml.Mapping &&
                        ((Yaml.Mapping) block).getEntries().stream()
                                .anyMatch(entry -> key.equals(entry.getKey().getValue()));
            }
        });
    }
}
