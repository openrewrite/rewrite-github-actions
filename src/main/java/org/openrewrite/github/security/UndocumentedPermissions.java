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

import lombok.EqualsAndHashCode;
import lombok.Value;
import org.openrewrite.*;
import org.openrewrite.github.IsGitHubActionsWorkflow;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.yaml.JsonPathMatcher;
import org.openrewrite.yaml.YamlIsoVisitor;
import org.openrewrite.yaml.tree.Yaml;

import java.util.ArrayList;
import java.util.List;

import static java.util.Collections.emptyList;

@Value
@EqualsAndHashCode(callSuper = false)
public class UndocumentedPermissions extends Recipe {

    String displayName = "Document permissions usage";

    String description = "Add documentation comments for permissions blocks in GitHub Actions workflows. " +
                "Documenting permissions helps reviewers understand why specific permissions " +
                "are needed and ensures security-conscious development practices. " +
                "Based on [zizmor's undocumented-permissions audit](https://github.com/woodruffw/zizmor/blob/main/crates/zizmor/src/audit/undocumented_permissions.rs).";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                new IsGitHubActionsWorkflow(),
                new UndocumentedPermissionsVisitor()
        );
    }

    private static class UndocumentedPermissionsVisitor extends YamlIsoVisitor<ExecutionContext> {

        private static final JsonPathMatcher WORKFLOW_PERMISSIONS = new JsonPathMatcher("$.permissions");
        private static final JsonPathMatcher JOB_PERMISSIONS = new JsonPathMatcher("$.jobs.*.permissions");

        @Override
        public Yaml.Mapping.Entry visitMappingEntry(Yaml.Mapping.Entry entry, ExecutionContext ctx) {
            Yaml.Mapping.Entry mappingEntry = super.visitMappingEntry(entry, ctx);

            boolean workflowLevel = WORKFLOW_PERMISSIONS.matches(getCursor());
            if (workflowLevel || JOB_PERMISSIONS.matches(getCursor())) {
                List<String> undocumented = findUndocumented(mappingEntry);
                if (!undocumented.isEmpty()) {
                    return SearchResult.found(mappingEntry,
                            "No comment says why this " + (workflowLevel ? "workflow" : "job") + " needs " +
                                    String.join(", ", undocumented) + ". Add one.");
                }
            }

            return mappingEntry;
        }

        /**
         * One comment can explain the whole block, from above it or from the end of its first line. Otherwise, each
         * permission needs its own.
         */
        private List<String> findUndocumented(Yaml.Mapping.Entry entry) {
            if (!(entry.getValue() instanceof Yaml.Mapping)) {
                return emptyList(); // `read-all` and `write-all` are for `ExcessivePermissions` to find
            }
            List<Yaml.Mapping.Entry> permissions = ((Yaml.Mapping) entry.getValue()).getEntries();
            if (permissions.isEmpty() ||
                    hasComment(YamlHelper.getCommentsAbove(entry.getPrefix())) ||
                    hasComment(YamlHelper.firstLine(permissions.get(0).getPrefix()))) {
                return emptyList();
            }

            List<String> undocumented = new ArrayList<>();
            Cursor block = new Cursor(getCursor(), entry.getValue());
            for (Yaml.Mapping.Entry permission : permissions) {
                if (!isSelfExplanatory(permission) &&
                        !hasComment(YamlHelper.getCommentsAbove(permission.getPrefix())) &&
                        !hasComment(YamlHelper.getTrailingComment(new Cursor(block, permission)))) {
                    undocumented.add("`" + permission.getKey().getValue() + ": " + YamlHelper.getScalarValue(permission.getValue()) + "`");
                }
            }
            return undocumented;
        }

        private boolean isSelfExplanatory(Yaml.Mapping.Entry permission) {
            String access = YamlHelper.getScalarValue(permission.getValue());
            return "none".equals(access) || "read".equals(access) && "contents".equals(permission.getKey().getValue());
        }

        private boolean hasComment(String prefix) {
            for (String line : prefix.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.startsWith("#") && trimmed.length() > 1) {
                    return true;
                }
            }
            return false;
        }
    }
}
