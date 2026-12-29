package org.leavesmc.leaves.carpet;

import org.bukkit.Bukkit;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent.Cause;

import java.util.Map;

import static org.leavesmc.leaves.carpet.CarpetRuleRegistry.format;
import static org.leavesmc.leaves.carpet.CarpetRuleRegistry.get;

/** One mutation path for Brigadier, clientCommand and carpet:rule. */
final class CarpetRuleChanges {
    private CarpetRuleChanges() {}

    static boolean readOnly(String name) {
        return name.equals("removed") || name.equals("carpetCommandPermissionLevel");
    }

    static String change(String name, String text, Cause cause, CarpetTranslations language) {
        if (!Bukkit.isPrimaryThread()) throw new IllegalStateException("Carpet requires the server thread");
        var binding = get(name);
        if (readOnly(name)) {
            throw new CarpetTranslations.RuleError("error.readOnly", name);
        }
        Object value;
        try {
            value = text == null ? binding.defaultValue() : binding.parse(text);
        } catch (NumberFormatException invalid) {
            throw new CarpetTranslations.RuleError("error.invalidValue", name);
        }
        Object old = binding.value();
        if (!value.equals(CarpetConfigLifecycle.savedValue(name))) {
            if (CarpetConfigHooks.SHARED.containsKey(name)) {
                CarpetConfigHooks.shared(name).set(format(value), cause);
            } else {
                CarpetConfigLifecycle.save(binding, value);
                if (!binding.restart()) {
                    binding.apply(value);
                    CarpetRuleObservers.changed(Map.of(name, old), cause);
                }
            }
        }
        return name + " = " + format(value) + (binding.restart() && !value.equals(old) ? " (" + language.tr("menu.restart") + ")" : "");
    }

    static void applyShared(String name, Object value, Cause cause) {
        var binding = get(name);
        Object old = binding.value();
        if (old.equals(value)) return;
        CarpetConfigLifecycle.sharedChanged(name, value);
        binding.apply(value);
        CarpetRuleObservers.changed(Map.of(name, old), cause);
    }
}
