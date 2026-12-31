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
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.github.IsGitHubActionsFile;
import org.openrewrite.internal.StringUtils;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.yaml.YamlIsoVisitor;
import org.openrewrite.yaml.tree.Yaml;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.regex.Pattern;

@Value
@EqualsAndHashCode(callSuper = false)
public class TrustedPublishing extends Recipe {

    private static final Set<String> KNOWN_PYTHON_TP_REGISTRIES = new HashSet<>(Arrays.asList(
            "https://upload.pypi.org/legacy/",
            "https://test.pypi.org/legacy/"
    ));

    private static final Set<String> KNOWN_RUBY_TP_REGISTRIES = new HashSet<>(Arrays.asList(
            "https://rubygems.org"
    ));

    private static final Set<String> KNOWN_NPM_TP_REGISTRIES = new HashSet<>(Arrays.asList(
            "https://registry.npmjs.org",
            "https://registry.npmjs.org/"
    ));

    // Regex patterns for manual publishing commands
    private static final Pattern[] MANUAL_PUBLISH_PATTERNS = {
            Pattern.compile("(?s)twine\\s+(.+\\s+)?upload"),
            Pattern.compile("(?s)cargo\\s+(.+\\s+)?publish"),
            Pattern.compile("(?s)npm\\s+(.+\\s+)?publish"),
            Pattern.compile("(?s)yarn\\s+(.+\\s+)?npm\\s+publish"),
            Pattern.compile("(?s)pnpm\\s+(.+\\s+)?publish"),
            Pattern.compile("(?s)gem\\s+(.+\\s+)?push"),
            Pattern.compile("(?s)uv\\s+(.+\\s+)?publish"),
            Pattern.compile("(?s)hatch\\s+(.+\\s+)?publish"),
            Pattern.compile("(?s)pdm\\s+(.+\\s+)?publish")
    };

    // `-n` means something else to `hatch`
    private static final Pattern DRY_RUN_PATTERN =
            Pattern.compile("\\s--dry-run(=true)?(?![^\\s\"')])|\\b(cargo|yarn)\\s.*\\s-n(?![^\\s\"')])");

    // Quoted text comes first, because a `#` in it doesn't start a comment
    private static final Pattern QUOTED_OR_COMMENT_PATTERN =
            Pattern.compile("(\"[^\"\\\\]*+(?:\\\\.[^\"\\\\]*+)*+\"|'[^']*+')|(?<!\\S)#.*");

    private static final Pattern EXPRESSION_PATTERN = Pattern.compile("\\$\\{\\{.*?}}", Pattern.DOTALL);
    private static final Pattern LONG_LIVED_SECRET_PATTERN =
            Pattern.compile("\\$\\{\\{[^}]*\\bsecrets\\.(?!GITHUB_TOKEN\\b)");

    String displayName = "Find manual credentials instead of trusted publishing";

    String description = "Find workflows that use manual credentials for publishing instead of OIDC trusted publishing. " +
                "Trusted publishing eliminates the need for long-lived API tokens and provides better security " +
                "through short-lived, automatically-rotated tokens. " +
                "Based on [zizmor's use-trusted-publishing audit](https://github.com/woodruffw/zizmor/blob/main/crates/zizmor/src/audit/use_trusted_publishing.rs).";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                new IsGitHubActionsFile(),
                new TrustedPublishingVisitor()
        );
    }

    private static class TrustedPublishingVisitor extends YamlIsoVisitor<ExecutionContext> {

        @Override
        public Yaml.Mapping.Entry visitMappingEntry(Yaml.Mapping.Entry entry, ExecutionContext ctx) {
            Yaml.Mapping.Entry mappingEntry = super.visitMappingEntry(entry, ctx);

            // Check for problematic actions
            if (isUsesEntry(mappingEntry)) {
                return checkUsesEntry(mappingEntry);
            }

            // Check for problematic run commands
            if (isRunEntry(mappingEntry)) {
                return checkRunEntry(mappingEntry);
            }

            return checkWithEntry(mappingEntry);
        }

        private boolean isUsesEntry(Yaml.Mapping.Entry entry) {
            if (!(entry.getKey() instanceof Yaml.Scalar)) {
                return false;
            }
            Yaml.Scalar key = (Yaml.Scalar) entry.getKey();
            return "uses".equals(key.getValue());
        }

        private boolean isRunEntry(Yaml.Mapping.Entry entry) {
            if (!(entry.getKey() instanceof Yaml.Scalar)) {
                return false;
            }
            Yaml.Scalar key = (Yaml.Scalar) entry.getKey();
            return "run".equals(key.getValue());
        }

        private Yaml.Mapping.Entry checkUsesEntry(Yaml.Mapping.Entry entry) {
            Object step = getCursor().getParentTreeCursor().getValue();
            if (step instanceof Yaml.Mapping && findManualCredentialInput((Yaml.Mapping) step) != null) {
                return SearchResult.found(entry,
                        "This step sets up manual credentials for publishing. Use trusted publishing instead, which uses short-lived OIDC tokens.");
            }
            return entry;
        }

        /**
         * The input that makes a step publish with manual credentials to a registry that supports trusted publishing.
         * Each of these actions publishes to such a registry unless another one is given.
         */
        private @Nullable String findManualCredentialInput(Yaml.Mapping step) {
            String action = null;
            for (Yaml.Mapping.Entry stepEntry : step.getEntries()) {
                if ("uses".equals(stepEntry.getKey().getValue())) {
                    action = YamlHelper.getScalarValue(stepEntry.getValue());
                }
            }
            if (action == null) {
                return null;
            }

            if (action.startsWith("pypa/gh-action-pypi-publish")) {
                return isSet(step, "password") &&
                        isRegistryIn(KNOWN_PYTHON_TP_REGISTRIES, step, "repository-url") &&
                        isRegistryIn(KNOWN_PYTHON_TP_REGISTRIES, step, "repository_url") ? "password" : null;
            }
            if (action.startsWith("rubygems/release-gem")) {
                return "false".equals(getInput(step, "setup-trusted-publisher")) ? "setup-trusted-publisher" : null;
            }
            if (action.startsWith("rubygems/configure-rubygems-credentials")) {
                return isSet(step, "api-token") &&
                        isRegistryIn(KNOWN_RUBY_TP_REGISTRIES, step, "gem-server") ? "api-token" : null;
            }
            if (action.startsWith("actions/setup-node")) {
                return "true".equals(getInput(step, "always-auth")) &&
                        isRegistryIn(KNOWN_NPM_TP_REGISTRIES, step, "registry-url") ? "always-auth" : null;
            }
            return null;
        }

        private @Nullable String getInput(Yaml.Mapping step, String input) {
            return YamlHelper.findNestedScalarValue(step, "with", input);
        }

        private boolean isSet(Yaml.Mapping step, String input) {
            String value = getInput(step, input);
            return StringUtils.isNotEmpty(value);
        }

        private boolean isRegistryIn(Set<String> registries, Yaml.Mapping step, String input) {
            String registry = getInput(step, input);
            return registry == null || registries.contains(registry);
        }

        private Yaml.Mapping.Entry checkRunEntry(Yaml.Mapping.Entry entry) {
            if (entry.getValue() instanceof Yaml.Scalar &&
                    publishes((Yaml.Scalar) entry.getValue()) &&
                    (!hasIdTokenPermission() || usesLongLivedSecret(getCursor().getParentTreeCursor().getValue()))) {
                return SearchResult.found(entry,
                        "If this publishes with a long-lived token, switch to trusted publishing, which uses short-lived OIDC tokens.");
            }

            return entry;
        }

        private boolean publishes(Yaml.Scalar run) {
            String script = EXPRESSION_PATTERN.matcher(run.getValue()).replaceAll("");
            if (run.getStyle() != Yaml.Scalar.Style.LITERAL) {
                // Only a blank line separates two commands here
                script = script.replaceAll("\n(?!\\s*\n)", " ");
            }
            script = QUOTED_OR_COMMENT_PATTERN.matcher(script).replaceAll("$1").replaceAll("\\\\\r?\n", " ");

            for (String command : script.split("[\n;|]|&&")) {
                if (!DRY_RUN_PATTERN.matcher(command).find()) {
                    for (Pattern pattern : MANUAL_PUBLISH_PATTERNS) {
                        if (pattern.matcher(command).find()) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        /**
         * Trusted publishing needs this permission. The permissions of a job replace those of the workflow.
         */
        private boolean hasIdTokenPermission() {
            Iterator<Object> mappings = getCursor().getPath(Yaml.Mapping.class::isInstance);
            while (mappings.hasNext()) {
                for (Yaml.Mapping.Entry entry : ((Yaml.Mapping) mappings.next()).getEntries()) {
                    if ("permissions".equals(entry.getKey().getValue())) {
                        return entry.getValue() instanceof Yaml.Mapping ?
                                "write".equals(YamlHelper.findScalarValue((Yaml.Mapping) entry.getValue(), "id-token")) :
                                "write-all".equals(YamlHelper.getScalarValue(entry.getValue()));
                    }
                }
            }
            return false;
        }

        /**
         * The permission alone doesn't prove that a step uses trusted publishing, because npm needs it for provenance too.
         */
        private boolean usesLongLivedSecret(Yaml.Mapping step) {
            if (isLongLivedSecret(YamlHelper.findScalarValue(step, "run"))) {
                return true;
            }
            // A step also sees the variables of its job and of the workflow
            Iterator<Object> mappings = getCursor().getPath(Yaml.Mapping.class::isInstance);
            while (mappings.hasNext()) {
                Yaml.Mapping env = YamlHelper.findMappingWithKey((Yaml.Mapping) mappings.next(), "env");
                if (env != null && env.getEntries().stream()
                        .anyMatch(entry -> isLongLivedSecret(YamlHelper.getScalarValue(entry.getValue())))) {
                    return true;
                }
            }
            return false;
        }

        private boolean isLongLivedSecret(@Nullable String value) {
            return value != null && LONG_LIVED_SECRET_PATTERN.matcher(value).find();
        }

        private Yaml.Mapping.Entry checkWithEntry(Yaml.Mapping.Entry entry) {
            Cursor with = getCursor().getParentTreeCursor().getParentTreeCursor();
            if (!(with.getValue() instanceof Yaml.Mapping.Entry) ||
                    !"with".equals(((Yaml.Mapping.Entry) with.getValue()).getKey().getValue())) {
                return entry;
            }

            String input = findManualCredentialInput(with.getParentTreeCursor().getValue());
            if (input == null || !input.equals(entry.getKey().getValue())) {
                return entry;
            }

            switch (input) {
                case "password":
                    return SearchResult.found(entry,
                            "This step uses a password. PyPI supports trusted publishing, which doesn't need one.");
                case "api-token":
                    return SearchResult.found(entry,
                            "This step uses an API token. RubyGems supports trusted publishing, which doesn't need one.");
                case "always-auth":
                    return SearchResult.found(entry,
                            "`always-auth` sends the npm token with every request. " +
                                    "The npm registry supports trusted publishing, which doesn't need a token.");
                default:
                    return SearchResult.found(entry,
                            "This turns off trusted publishing, so the step needs manual credentials.");
            }
        }
    }
}
