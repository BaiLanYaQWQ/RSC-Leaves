package org.leavesmc.leaves.carpet;

import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Org action text uses the same per-recipient locale as Leaves' Carpet commands. */
record CarpetOrgTranslations(String language) {
    private static final Map<String, String> ENGLISH = load("en_us");
    private static final Map<String, String> SIMPLIFIED = load("zh_cn");
    private static final Map<String, String> TRADITIONAL = load("zh_tw");

    private static Map<String, String> load(String code) {
        try (var input = CarpetOrgTranslations.class.getResourceAsStream("/assets/carpet/org/" + code + ".json")) {
            if (input == null) throw new IOException("Missing action dictionary");
            var values = new HashMap<String, String>();
            JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject()
                .entrySet().forEach(entry -> values.put(entry.getKey(), entry.getValue().getAsString()));
            return Map.copyOf(values);
        } catch (IOException | RuntimeException failure) {
            LogUtils.getLogger().warn("Cannot load Org action translations for {}", code, failure);
            return Map.of();
        }
    }

    static CarpetOrgTranslations forSource(CommandSourceStack source) {
        return new CarpetOrgTranslations(CarpetTranslations.languageFor(source == null ? null : source.getBukkitSender()));
    }

    String text(String key, String fallback) {
        String english = ENGLISH.getOrDefault(key, fallback);
        return switch (language) {
            case "zh_cn" -> SIMPLIFIED.getOrDefault(key, english);
            case "zh_tw" -> TRADITIONAL.getOrDefault(key, english);
            default -> english;
        };
    }

    MutableComponent message(String key, String fallback, Object... args) {
        return Component.translatableWithFallback(key, text(key, fallback), args);
    }
}
