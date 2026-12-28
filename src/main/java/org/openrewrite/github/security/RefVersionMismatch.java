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
import org.openrewrite.marker.SearchResult;
import org.openrewrite.yaml.YamlIsoVisitor;
import org.openrewrite.yaml.tree.Yaml;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Value
@EqualsAndHashCode(callSuper = false)
public class RefVersionMismatch extends Recipe {

    private static final Pattern SHA_PATTERN = Pattern.compile("^[a-f0-9]{40}$");

    // Version comment patterns - matches various comment formats
    private static final Pattern[] VERSION_COMMENT_PATTERNS = {
            Pattern.compile("#\\s*tag\\s*=\\s*(v?\\d+(?:\\.\\d+)*(?:\\.\\d+)?)"),
            Pattern.compile("#\\s*(v?\\d+(?:\\.\\d+)*(?:\\.\\d+)?)\\s*$"),
            Pattern.compile("#\\s*(?:version|ver)\\s*[:=]\\s*(v?\\d+(?:\\.\\d+)*(?:\\.\\d+)?)"),
            Pattern.compile("#\\s*tag\\s*=\\s*([vV]?\\d+)"),
    };

    String displayName = "Find commit SHAs with potentially mismatched version comments";

    String description = "Find GitHub Actions that are pinned to commit SHAs but have version comments that may not match the actual pinned version. " +
                "This can lead to confusion about which version is actually being used and potential security issues if the comment " +
                "misleads developers about the pinned version. " +
                "Based on [zizmor's `ref-version-mismatch` audit](https://github.com/woodruffw/zizmor/blob/main/crates/zizmor/src/audit/ref_version_mismatch.rs).";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                new IsGitHubActionsFile(),
                new RefVersionMismatchVisitor()
        );
    }

    private static class RefVersionMismatchVisitor extends YamlIsoVisitor<ExecutionContext> {

        @Override
        public Yaml.Mapping.Entry visitMappingEntry(Yaml.Mapping.Entry entry, ExecutionContext ctx) {
            Yaml.Mapping.Entry mappingEntry = super.visitMappingEntry(entry, ctx);

            if (isUsesEntry(mappingEntry)) {
                return checkUsesEntry(mappingEntry);
            }

            return mappingEntry;
        }

        private boolean isUsesEntry(Yaml.Mapping.Entry entry) {
            if (!(entry.getKey() instanceof Yaml.Scalar)) {
                return false;
            }
            Yaml.Scalar key = (Yaml.Scalar) entry.getKey();
            return "uses".equals(key.getValue());
        }

        private Yaml.Mapping.Entry checkUsesEntry(Yaml.Mapping.Entry entry) {
            if (!(entry.getValue() instanceof Yaml.Scalar)) {
                return entry;
            }

            String usesValue = ((Yaml.Scalar) entry.getValue()).getValue();

            if (YamlHelper.isLocalOrDockerUses(usesValue)) {
                return entry;
            }

            // Check if it's pinned to a commit SHA
            String[] parts = usesValue.split("@", 2);
            if (parts.length < 2) {
                return entry; // No version specified
            }

            String version = parts[1];
            if (!SHA_PATTERN.matcher(version).matches()) {
                return entry; // Not a commit SHA
            }

            String versionComment = findVersionComment(entry);
            if (versionComment != null && !isKnownVersion(parts[0], version, versionComment)) {
                return SearchResult.found(entry,
                        "This action is pinned to a commit SHA, and its version comment may not match. " +
                                "Check that the SHA is the commit for that version.");
            }

            return entry;
        }

        private @Nullable String findVersionComment(Yaml.Mapping.Entry entry) {
            String found = findVersion(YamlHelper.getTrailingComment(getCursor()));
            if (found == null) {
                found = findVersion(YamlHelper.getCommentsAbove(entry.getPrefix()));
            }
            if (found == null) {
                // A comment above the step belongs to its action as well
                Yaml.Sequence.Entry step = getCursor().firstEnclosing(Yaml.Sequence.Entry.class);
                found = step == null ? null : findVersion(YamlHelper.getCommentsAbove(step.getPrefix()));
            }
            return found;
        }

        private @Nullable String findVersion(String text) {
            for (Pattern pattern : VERSION_COMMENT_PATTERNS) {
                Matcher matcher = pattern.matcher(text);
                if (matcher.find()) {
                    return matcher.group(1);
                }
            }
            return null;
        }

        /**
         * Whether the built-in mapping has the commit as the version in the comment, or as a release of it, such as
         * {@code v4.1.0} for {@code v4}.
         */
        private boolean isKnownVersion(String action, String sha, String versionComment) {
            String prefix = action + "@";
            String version = stripV(versionComment);
            for (Map.Entry<String, String> known : KnownShas.BY_REF.entrySet()) {
                if (sha.equals(known.getValue()) && known.getKey().startsWith(prefix)) {
                    String knownVersion = stripV(known.getKey().substring(prefix.length()));
                    if (knownVersion.equals(version) || knownVersion.startsWith(version + ".")) {
                        return true;
                    }
                }
            }
            return false;
        }

        private String stripV(String version) {
            return version.replaceFirst("^[vV]", "");
        }
    }

    private static class KnownShas {
        static final Map<String, String> BY_REF = PinGitHubActionsToSha.loadKnownShas();
    }
}
