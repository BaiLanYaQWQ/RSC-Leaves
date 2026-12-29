// SPDX-License-Identifier: MIT
package org.leavesmc.leaves.carpet;

import com.google.gson.Gson;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Metadata extracted from the pinned upstream declarations, rather than inferred from field names.
 */
public final class CarpetRuleMetadata {
    private static final Set<String> HIDDEN_RULES = Set.of(
            "applyToolEffectsImmediately", "forceRestock", "autoSyncPlayerStatus", "totemOfUndyingInvincibleTime",
            "experienceOrbMerge", "quickShulker", "disableFurnaceDropExperience", "itemPickupRangeExpand",
            "itemPickupRangeExpandPlayerControl", "truePeacefulMode", "fakePlayerAutoRestock", "noToolBreak"
    );

    public record Rule(String name, String project, String type, String description,
                       List<String> extra, List<String> categories, List<String> options,
                       boolean strict, String source) {
        public Rule {
            // Local mode only. The Carpet wire protocol still receives one of the six actual locales.
            if (name.equals("language")) {
                var modes = new ArrayList<>(options);
                modes.add(CarpetTranslations.AUTO);
                options = List.copyOf(modes);
            }
            // A few upstream declarations use abbreviated tags or inconsistent casing.
            var tags = new LinkedHashSet<String>();
            for (String tag : categories) {
                tags.add(switch (tag) {
                    case "r" -> "survival";
                    case "c" -> "creative";
                    case "AMS_NETWORK" -> "AMS_network";
                    default -> tag;
                });
            }
            if (isHidden(name)) tags.add("hidden");
            categories = List.copyOf(tags);
        }

        boolean matches(String term, CarpetTranslations language) {
            String lower = term.toLowerCase(Locale.ROOT);
            return name.toLowerCase(Locale.ROOT).contains(lower)
                    || language.title(name).toLowerCase(Locale.ROOT).contains(lower)
                    || language.description(name).toLowerCase(Locale.ROOT).contains(lower)
                    || categories.stream().anyMatch(tag -> tag.equalsIgnoreCase(term) || language.category(tag).equalsIgnoreCase(term))
                    || Arrays.asList(description.toLowerCase(Locale.ROOT).split("\\W+")).contains(lower);
        }
    }

    private static final Map<String, Rule> RULES = load();

    private CarpetRuleMetadata() {
    }

    public static boolean isHidden(String name) {
        return HIDDEN_RULES.contains(name);
    }

    private static Map<String, Rule> load() {
        try (var stream = CarpetRuleMetadata.class.getResourceAsStream("/assets/carpet/rules.json")) {
            if (stream == null) throw new IllegalStateException("Missing pinned Carpet rule metadata");
            Rule[] rules = new Gson().fromJson(new InputStreamReader(stream, StandardCharsets.UTF_8), Rule[].class);
            Map<String, Rule> result = new TreeMap<>();
            for (Rule rule : rules) result.putIfAbsent(rule.name, rule);
            return Collections.unmodifiableMap(result);
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    public static Rule get(String name) {
        Rule rule = RULES.get(name);
        return rule != null ? rule : new Rule(name, "Leaves", "", "", List.of(), List.of(), List.of(), false, "");
    }

    public static SortedSet<String> categories() {
        var result = new TreeSet<String>();
        for (String name : CarpetRuleRegistry.availableNames()) result.addAll(get(name).categories());
        return Collections.unmodifiableSortedSet(result);
    }

    public static List<String> options(String name) {
        List<String> options = get(name).options();
        if (!options.isEmpty()) return options;
        return CarpetRuleRegistry.get(name).field().getType() == boolean.class ? List.of("true", "false") : List.of();
    }
}
