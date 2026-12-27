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

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.openrewrite.Cursor;
import org.openrewrite.yaml.tree.Yaml;

import java.util.List;

/**
 * Utility class containing common patterns for working with YAML LST in OpenRewrite recipes.
 * These methods help eliminate code duplication and provide idiomatic ways to work with YAML structures.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class YamlHelper {

    /**
     * Safely extracts the string value from a YAML block if it's a scalar.
     *
     * @param block The YAML block to extract value from
     * @return The string value if block is a Yaml.Scalar, null otherwise
     */
    public static @Nullable String getScalarValue(Yaml.Block block) {
        return block instanceof Yaml.Scalar ? ((Yaml.Scalar) block).getValue() : null;
    }

    /**
     * Finds a mapping entry with the given key in a YAML mapping.
     *
     * @param mapping The YAML mapping to search in
     * @param key The key to look for
     * @return The Yaml.Mapping if found, null otherwise
     */
    private static Yaml.@Nullable Mapping findMappingWithKey(Yaml.Mapping mapping, String key) {
        for (Yaml.Mapping.Entry entry : mapping.getEntries()) {
            if (key.equals(entry.getKey().getValue()) && entry.getValue() instanceof Yaml.Mapping) {
                return (Yaml.Mapping) entry.getValue();
            }
        }
        return null;
    }

    /**
     * Finds a scalar value for a given key in a YAML mapping.
     *
     * @param mapping The YAML mapping to search in
     * @param key The key to look for
     * @return The scalar value if found, null otherwise
     */
    private static @Nullable String findScalarValue(Yaml.Mapping mapping, String key) {
        for (Yaml.Mapping.Entry entry : mapping.getEntries()) {
            if (key.equals(entry.getKey().getValue())) {
                return getScalarValue(entry.getValue());
            }
        }
        return null;
    }

    /**
     * Finds a nested scalar value by traversing through a parent key to a child key.
     * For example, findNestedScalarValue(mapping, "with", "path") would find the value at with.path
     *
     * @param mapping The YAML mapping to search in
     * @param parentKey The parent key (e.g., "with")
     * @param childKey The child key (e.g., "path")
     * @return The nested scalar value if found, null otherwise
     */
    public static @Nullable String findNestedScalarValue(Yaml.Mapping mapping, String parentKey, String childKey) {
        Yaml.Mapping parentMapping = findMappingWithKey(mapping, parentKey);
        if (parentMapping == null) {
            return null;
        }
        return findScalarValue(parentMapping, childKey);
    }

    /**
     * Whether a {@code uses:} value refers to the same repository ({@code ./…}, or {@code $/…} as
     * introduced with workflow dependency lockfiles) or to a Docker image, rather than to an
     * {@code owner/repo@ref} action or reusable workflow.
     */
    public static boolean isLocalOrDockerUses(String usesValue) {
        return usesValue.startsWith("./") || usesValue.startsWith("$/") || usesValue.startsWith("docker://");
    }

    /**
     * The whitespace and comment that follow a mapping entry on its last line. The parser keeps them at the start of
     * the prefix of whatever comes next, which may be a sibling of the entry, a sibling of a parent or the document end.
     */
    public static String getTrailingComment(Cursor entryCursor) {
        Cursor cursor = entryCursor;
        while (!(cursor.getValue() instanceof Yaml.Document)) {
            Yaml current = cursor.getValue();
            cursor = cursor.getParentTreeCursor();
            String next = null;
            if (cursor.getValue() instanceof Yaml.Mapping) {
                Yaml.Mapping mapping = cursor.getValue();
                Yaml.Mapping.Entry sibling = findNext(mapping.getEntries(), current);
                next = sibling == null ? mapping.getClosingBracePrefix() : sibling.getPrefix();
            } else if (cursor.getValue() instanceof Yaml.Sequence) {
                Yaml.Sequence sequence = cursor.getValue();
                Yaml.Sequence.Entry sibling = findNext(sequence.getEntries(), current);
                next = sibling == null ? sequence.getClosingBracketPrefix() : sibling.getPrefix();
            }
            if (next != null) {
                return firstLine(next);
            }
        }
        return firstLine(((Yaml.Document) cursor.getValue()).getEnd().getPrefix());
    }

    /**
     * The comments on the lines above an element. The first line of its prefix belongs to the element before it.
     */
    public static String getCommentsAbove(String prefix) {
        return prefix.substring(firstLine(prefix).length());
    }

    public static String firstLine(String prefix) {
        int newline = prefix.indexOf('\n');
        return newline < 0 ? prefix : prefix.substring(0, newline);
    }

    private static <Y extends Yaml> @Nullable Y findNext(List<Y> siblings, Yaml current) {
        for (int i = 0; i < siblings.size() - 1; i++) {
            if (siblings.get(i).getId().equals(current.getId())) {
                return siblings.get(i + 1);
            }
        }
        return null;
    }
}
