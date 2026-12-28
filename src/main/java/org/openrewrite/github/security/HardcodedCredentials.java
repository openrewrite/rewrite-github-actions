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
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.github.IsGitHubActionsWorkflow;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.yaml.JsonPathMatcher;
import org.openrewrite.yaml.YamlIsoVisitor;
import org.openrewrite.yaml.tree.Yaml;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Value
@EqualsAndHashCode(callSuper = false)
public class HardcodedCredentials extends Recipe {

    private static final Pattern GITHUB_EXPRESSION_PATTERN = Pattern.compile("\\$\\{\\{.*?\\}\\}", Pattern.DOTALL);
    private static final Pattern LETTER_OR_DIGIT = Pattern.compile("[\\p{L}\\p{N}]");

    String displayName = "Find hardcoded container credentials";

    String description = "Detects hardcoded credentials in GitHub Actions container configurations. " +
                "Container registry passwords should use secrets instead of hardcoded values. " +
                "Based on [zizmor's hardcoded-container-credentials audit](https://github.com/woodruffw/zizmor/blob/main/crates/zizmor/src/audit/hardcoded_container_credentials.rs).";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                new IsGitHubActionsWorkflow(),
                new HardcodedCredentialsVisitor()
        );
    }

    private static class HardcodedCredentialsVisitor extends YamlIsoVisitor<ExecutionContext> {

        private static final JsonPathMatcher CONTAINER_PASSWORD = new JsonPathMatcher("$.jobs.*.container.credentials.password");
        private static final JsonPathMatcher SERVICE_PASSWORD = new JsonPathMatcher("$.jobs.*.services.*.credentials.password");

        @Override
        public Yaml.Mapping.Entry visitMappingEntry(Yaml.Mapping.Entry entry, ExecutionContext ctx) {
            Yaml.Mapping.Entry mappingEntry = super.visitMappingEntry(entry, ctx);

            if (CONTAINER_PASSWORD.matches(getCursor()) || SERVICE_PASSWORD.matches(getCursor())) {
                String passwordValue = getPasswordValue(mappingEntry);
                if (passwordValue != null && isHardcodedPassword(passwordValue)) {
                    return SearchResult.found(mappingEntry,
                            (GITHUB_EXPRESSION_PATTERN.matcher(passwordValue).find() ?
                                    "Part of this password is hardcoded in the workflow. Read all of it" :
                                    "This password is hardcoded in the workflow. Read it") +
                                    " from a secret, such as `${{ secrets.REGISTRY_PASSWORD }}`.");
                }
            }

            return mappingEntry;
        }

        private String getPasswordValue(Yaml.Mapping.Entry entry) {
            if (entry.getValue() instanceof Yaml.Scalar) {
                return ((Yaml.Scalar) entry.getValue()).getValue();
            }
            return null;
        }

        private boolean isHardcodedPassword(String passwordValue) {
            Matcher expressions = GITHUB_EXPRESSION_PATTERN.matcher(passwordValue);
            // Punctuation between expressions, as in `${{ secrets.USER }}:${{ secrets.TOKEN }}`, gives nothing away
            return !expressions.find() || LETTER_OR_DIGIT.matcher(expressions.replaceAll("")).find();
        }
    }
}
