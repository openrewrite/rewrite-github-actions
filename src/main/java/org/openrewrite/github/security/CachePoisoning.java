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
import org.openrewrite.yaml.YamlIsoVisitor;
import org.openrewrite.yaml.tree.Yaml;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Value
@EqualsAndHashCode(callSuper = false)
public class CachePoisoning extends Recipe {

    // Actions that typically publish artifacts
    private static final Set<String> PUBLISHER_ACTIONS = new HashSet<>(Arrays.asList(
            "pypa/gh-action-pypi-publish",
            "rubygems/release-gem",
            "jreleaser/release-action",
            "goreleaser/goreleaser-action",
            "softprops/action-gh-release",
            "release-drafter/release-drafter",
            "googleapis/release-please-action",
            "docker/build-push-action",
            "redhat-actions/push-to-registry"
    ));

    private static final Pattern SHA_PATTERN = Pattern.compile("^[a-f0-9]{40}$");
    private static final Pattern MAJOR_VERSION_PATTERN = Pattern.compile("^v?(\\d{1,9})");

    private static final Pattern RELEASE_BRANCH_PATTERN = Pattern.compile(".*release.*", Pattern.CASE_INSENSITIVE);

    String displayName = "Find cache poisoning vulnerabilities";

    String description = "Detects potential cache poisoning vulnerabilities in workflows that use caching and publish artifacts. " +
                "When workflows use caches during artifact publishing, attackers may be able to poison the cache " +
                "with malicious content that gets included in published artifacts. " +
                "Based on [zizmor's cache-poisoning audit](https://github.com/woodruffw/zizmor/blob/main/crates/zizmor/src/audit/cache_poisoning.rs).";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new IsGitHubActionsWorkflow(), new YamlIsoVisitor<ExecutionContext>() {
            private boolean isPublishingWorkflow = false;
            private boolean hasPublisherAction = false;

            @Override
            public Yaml.Document visitDocument(Yaml.Document document, ExecutionContext ctx) {
                // Reset state for each document
                isPublishingWorkflow = false;
                hasPublisherAction = false;

                // First pass: determine if this is a publishing workflow
                analyzeWorkflow(document);

                // Second pass: if it's a publishing workflow, look for cache usage
                if (isPublishingWorkflow || hasPublisherAction) {
                    return super.visitDocument(document, ctx);
                }

                return document;
            }

            private void analyzeWorkflow(Yaml.Document document) {
                if (document.getBlock() instanceof Yaml.Mapping) {
                    Yaml.Mapping workflowMapping = (Yaml.Mapping) document.getBlock();

                    for (Yaml.Mapping.Entry entry : workflowMapping.getEntries()) {
                        if (entry.getKey() instanceof Yaml.Scalar) {
                            String key = ((Yaml.Scalar) entry.getKey()).getValue();

                            if ("on".equals(key)) {
                                isPublishingWorkflow = isPublishingTrigger(entry.getValue());
                            } else if ("jobs".equals(key)) {
                                hasPublisherAction = hasPublisherActions(entry.getValue());
                            }
                        }
                    }
                }
            }

            private boolean isPublishingTrigger(Yaml.Block onValue) {
                String scalarTrigger = YamlHelper.getScalarValue(onValue);
                if (scalarTrigger != null) {
                    return "release".equals(scalarTrigger);
                }
                if (onValue instanceof Yaml.Sequence) {
                    Yaml.Sequence sequence = (Yaml.Sequence) onValue;
                    for (Yaml.Sequence.Entry seqEntry : sequence.getEntries()) {
                        String trigger = YamlHelper.getScalarValue(seqEntry.getBlock());
                        if ("release".equals(trigger)) {
                            return true;
                        }
                    }
                } else if (onValue instanceof Yaml.Mapping) {
                    Yaml.Mapping mapping = (Yaml.Mapping) onValue;
                    for (Yaml.Mapping.Entry triggerEntry : mapping.getEntries()) {
                        String trigger = triggerEntry.getKey().getValue();
                        if ("release".equals(trigger)) {
                            return true;
                        }
                        if ("push".equals(trigger)) {
                            // Check for release branches or tags
                            if (isReleasePush(triggerEntry.getValue())) {
                                return true;
                            }
                        }
                    }
                }
                return false;
            }

            private boolean isReleasePush(Yaml.Block pushConfig) {
                if (pushConfig instanceof Yaml.Mapping) {
                    Yaml.Mapping mapping = (Yaml.Mapping) pushConfig;
                    for (Yaml.Mapping.Entry entry : mapping.getEntries()) {
                        if (entry.getKey() instanceof Yaml.Scalar) {
                            String key = ((Yaml.Scalar) entry.getKey()).getValue();
                            if ("tags".equals(key)) {
                                return true; // Pushing tags suggests release
                            }
                            if ("branches".equals(key)) {
                                // Check if any branch name suggests release
                                return hasReleaseBranches(entry.getValue());
                            }
                        }
                    }
                }
                return false;
            }

            private boolean hasReleaseBranches(Yaml.Block branchesValue) {
                if (branchesValue instanceof Yaml.Sequence) {
                    Yaml.Sequence sequence = (Yaml.Sequence) branchesValue;
                    for (Yaml.Sequence.Entry entry : sequence.getEntries()) {
                        String branch = YamlHelper.getScalarValue(entry.getBlock());
                        if (branch != null && RELEASE_BRANCH_PATTERN.matcher(branch).matches()) {
                            return true;
                        }
                    }
                }
                return false;
            }

            private boolean hasPublisherActions(Yaml.Block jobsValue) {
                if (jobsValue instanceof Yaml.Mapping) {
                    Yaml.Mapping jobsMapping = (Yaml.Mapping) jobsValue;
                    for (Yaml.Mapping.Entry jobEntry : jobsMapping.getEntries()) {
                        if (jobEntry.getValue() instanceof Yaml.Mapping) {
                            Yaml.Mapping jobMapping = (Yaml.Mapping) jobEntry.getValue();
                            if (jobHasPublisherAction(jobMapping)) {
                                return true;
                            }
                        }
                    }
                }
                return false;
            }

            private boolean jobHasPublisherAction(Yaml.Mapping jobMapping) {
                for (Yaml.Mapping.Entry entry : jobMapping.getEntries()) {
                    if (entry.getKey() instanceof Yaml.Scalar && "steps".equals(((Yaml.Scalar) entry.getKey()).getValue())) {
                        if (entry.getValue() instanceof Yaml.Sequence) {
                            Yaml.Sequence stepsSequence = (Yaml.Sequence) entry.getValue();
                            for (Yaml.Sequence.Entry stepEntry : stepsSequence.getEntries()) {
                                if (stepEntry.getBlock() instanceof Yaml.Mapping) {
                                    Yaml.Mapping stepMapping = (Yaml.Mapping) stepEntry.getBlock();
                                    if (stepUsesPublisherAction(stepMapping)) {
                                        return true;
                                    }
                                }
                            }
                        }
                    }
                }
                return false;
            }

            private boolean stepUsesPublisherAction(Yaml.Mapping stepMapping) {
                for (Yaml.Mapping.Entry entry : stepMapping.getEntries()) {
                    if ("uses".equals(entry.getKey().getValue())) {
                        String uses = YamlHelper.getScalarValue(entry.getValue());
                        if (uses != null) {
                            String actionName = extractActionName(uses);
                            return PUBLISHER_ACTIONS.contains(actionName) &&
                                    (!"docker/build-push-action".equals(actionName) || pushesImage(stepMapping, uses));
                        }
                    }
                }
                return false;
            }

            // Before v2, `push` was on by default
            private boolean pushesImage(Yaml.Mapping step, String uses) {
                String outputs = YamlHelper.findNestedScalarValue(step, "with", "outputs");
                return isOn(step, "push", isOlderThan(2, uses)) ||
                        outputs != null && (outputs.contains("type=registry") || outputs.contains("push=true"));
            }

            @Override
            public Yaml.Mapping.Entry visitMappingEntry(Yaml.Mapping.Entry entry, ExecutionContext ctx) {
                Yaml.Mapping.Entry mappingEntry = super.visitMappingEntry(entry, ctx);

                if (isCachingStep(mappingEntry) && canRestoreCache()) {
                    return SearchResult.found(mappingEntry,
                            "This step can restore a poisoned cache, and its contents could end up in what this workflow publishes. " +
                                    "Turn off caching for this step.");
                }

                return mappingEntry;
            }

            private boolean isCachingStep(Yaml.Mapping.Entry entry) {
                if (!"uses".equals(entry.getKey().getValue())) {
                    return false;
                }

                String uses = YamlHelper.getScalarValue(entry.getValue());
                if (uses == null) {
                    return false;
                }

                Yaml.Mapping step = getCursor().getParentTreeCursor().getValue();
                switch (extractActionName(uses)) {
                    case "actions/cache":
                    case "Swatinem/rust-cache":
                        return !isTrue(step, "lookup-only");
                    case "actions/setup-java":
                    case "actions/setup-python":
                    case "graalvm/setup-graalvm":
                        return isSet(step, "cache");
                    case "actions/setup-node":
                        // Since v5, a `packageManager` in `package.json` turns the cache on as well
                        return isSet(step, "cache") ||
                                !isOlderThan(5, uses) && isOn(step, "package-manager-cache", true);
                    case "actions/setup-go":
                        return isOn(step, "cache", !isOlderThan(4, uses));
                    case "actions/setup-dotnet":
                        return isOn(step, "cache", false);
                    case "actions-rust-lang/setup-rust-toolchain":
                    case "jdx/mise-action":
                        return isOn(step, "cache", true);
                    case "astral-sh/setup-uv":
                        // The default was `false` before v5. Since then it is `auto`, which v10 turns off for releases.
                        String enableCache = YamlHelper.findNestedScalarValue(step, "with", "enable-cache");
                        return enableCache == null || "auto".equals(enableCache) ?
                                isOlderThan(10, uses) && !isOlderThan(5, uses) :
                                !"false".equals(enableCache);
                    case "ruby/setup-ruby":
                        return isOn(step, "bundler-cache", false);
                    case "PyO3/maturin-action":
                        return isOn(step, "sccache", false);
                    case "mlugg/setup-zig":
                        return isOn(step, "use-cache", true);
                    case "oven-sh/setup-bun":
                        return !isTrue(step, "no-cache");
                    case "DeterminateSystems/magic-nix-cache-action":
                        return isOn(step, "use-gha-cache", true);
                    case "gradle/actions/setup-gradle":
                        return !isTrue(step, "cache-disabled");
                    case "docker/setup-buildx-action":
                        // Only a Buildx that the action downloads is cached
                        return isSet(step, "version") && isOn(step, "cache-binary", true);
                    case "Mozilla-Actions/sccache-action":
                    case "nix-community/cache-nix-action":
                        return true;
                    default:
                        return false;
                }
            }

            private boolean isSet(Yaml.Mapping step, String input) {
                String value = YamlHelper.findNestedScalarValue(step, "with", input);
                return value != null && !value.isEmpty();
            }

            private boolean isTrue(Yaml.Mapping step, String input) {
                return "true".equals(YamlHelper.findNestedScalarValue(step, "with", input));
            }

            // An expression may turn the cache on, so only a plain `false` counts as off
            private boolean isOn(Yaml.Mapping step, String input, boolean byDefault) {
                String value = YamlHelper.findNestedScalarValue(step, "with", input);
                return value == null ? byDefault : !"false".equals(value);
            }

            /**
             * Whether an action is known to be older than a major version, from its tag or from the comment after its SHA.
             */
            private boolean isOlderThan(int majorVersion, String uses) {
                String ref = uses.substring(uses.indexOf('@') + 1);
                if (SHA_PATTERN.matcher(ref).matches()) {
                    ref = YamlHelper.getTrailingComment(getCursor()).replaceFirst("^\\s*#\\s*", "");
                }
                Matcher matcher = MAJOR_VERSION_PATTERN.matcher(ref);
                return matcher.find() && Integer.parseInt(matcher.group(1)) < majorVersion;
            }

            // The `cache-mode` of a job overrides that of the workflow
            private boolean canRestoreCache() {
                Iterator<Object> mappings = getCursor().getPath(Yaml.Mapping.class::isInstance);
                while (mappings.hasNext()) {
                    String cacheMode = YamlHelper.findScalarValue((Yaml.Mapping) mappings.next(), "cache-mode");
                    if (cacheMode != null) {
                        return !"none".equals(cacheMode) && !"write-only".equals(cacheMode);
                    }
                }
                return true;
            }

            private String extractActionName(String uses) {
                // Extract action name from "owner/repo@version" format
                if (uses.contains("@")) {
                    uses = uses.substring(0, uses.indexOf("@"));
                }
                return uses;
            }
        });
    }

}
