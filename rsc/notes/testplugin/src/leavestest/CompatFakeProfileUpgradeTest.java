package leavestest;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;

import java.lang.reflect.InvocationTargetException;

final class CompatFakeProfileUpgradeTest {
    static void run() throws Exception {
        var prepare = Class.forName("org.leavesmc.leaves.carpet.CarpetFakeProfiles").getDeclaredMethod("prepare", JsonObject.class);
        prepare.setAccessible(true);
        var original = json("""
            {
              "pos":{"x":8,"y":224,"z":8}, "direction":{"yaw":0,"pitch":0},
              "dimension":"minecraft:overworld", "gamemode":"survival",
              "_leaves_owner":"00000000-0000-0000-0000-000000000001", "_leaves_slot":4,
              "_leaves_actions":[], "_leaves_sprinting":true,
              "hand_action":{"jump":{"interval":17,"continuous":true}},
              "startup":[{"delay":3,"action":"attack"}],
              "script_action":{"rename":{"item":"*","new_name":"sample"}}
            }
            """);
        for (int version = 0; version <= 5; version++) {
            var input = original.deepCopy();
            input.addProperty(version == 2 ? "DataVersion" : "data_version", version);
            if (version >= 4) {
                input.add("simple_action", input.remove("hand_action"));
                input.add("startup_action", JsonParser.parseString("""
                    [{"delay":3,"function":{"type":"simple","value":"attack"}}]
                    """));
                input.remove("startup");
            }
            if (version == 5) input.add("script_action", json("""
                {"rename":{"item":"*","name":"sample"}}
                """));
            var before = input.deepCopy();
            var result = (JsonObject) prepare.invoke(null, input);
            check(input.equals(before) && !result.has("DataVersion") && result.get("data_version").getAsInt() == 5, "version " + version);
            check(result.equals(prepare.invoke(null, result)), "repeat upgrade");
            check(result.get("simple_action").equals(original.get("hand_action")) && !result.has("hand_action"), "simple actions");
            check(!result.has("startup") && result.getAsJsonArray("startup_action").get(0).equals(json("""
                {"delay":3,"function":{"type":"simple","value":"attack"}}
                """)), "startup delay and kind");
            check(result.getAsJsonObject("script_action").get("rename").equals(json("""
                {"item":"*","name":"sample"}
                """)), "rename migration");
            for (var key : original.keySet()) {
                if (key.startsWith("_leaves_")) check(result.get(key).equals(original.get(key)), key);
            }
        }
        var examples = JsonParser.parseString("""
            [
              [{"clean":{"item":"stone"}}, {"empty_the_container":{"item":"minecraft:stone"}}],
              [{"fill":{"allItem":true,"item":"diamond"}}, {"fill_the_container":{"item":"*","dropOther":true}}],
              [{"fill":{"dropOther":false}}, {"fill_the_container":{"item":"*","dropOther":false}}],
              [{"inventory_crafting":{"0":"stone"}}, {"inventory_craft":{"0":"stone"}}],
              [{"sorting":{"item":"*"}}, {"categorize":{"item":"*"}}],
              [{"planting":{}}, {"plant":{}}],
              [{"fill":{"item":"dirt"},"fill_the_container":{"item":"*"}}, {"fill_the_container":{"item":"*"}}],
              [{"rename":{"name":"current","new_name":"old"}}, {"rename":{"name":"current"}}]
            ]
            """).getAsJsonArray();
        for (var example : examples) {
            var pair = example.getAsJsonArray();
            var input = original.deepCopy();
            input.add("script_action", pair.get(0));
            var result = (JsonObject) prepare.invoke(null, input);
            check(result.get("script_action").equals(pair.get(1)), "version zero " + pair.get(0));
        }
        var current = (JsonObject) prepare.invoke(null, original);
        current.remove("data_version");
        current.add("startup", JsonParser.parseString("""
            [{"delay":1,"action":"kill"}]
            """));
        var mixed = (JsonObject) prepare.invoke(null, current);
        check(!mixed.has("startup") && mixed.get("startup_action").equals(current.get("startup_action")), "preserve current startup");
        var unknown = original.deepCopy();
        unknown.add("script_action", json("""
            {"fill":{"item":"leavestest:unknown_item"}}
            """));
        reject(prepare, unknown, "unknown item");
        for (String bad : new String[]{"-1", "6", "0.5", "4294967296", "null"}) {
            var input = original.deepCopy();
            input.add("data_version", JsonParser.parseString(bad));
            reject(prepare, input, "version " + bad);
        }
        for (String bad : new String[]{"[{\"delay\":0,\"action\":\"attack\"}]", "[{\"delay\":1,\"action\":\" \"}]"}) {
            var input = original.deepCopy();
            input.add("startup", JsonParser.parseString(bad));
            reject(prepare, input, "invalid migrated startup");
        }
        Bukkit.getLogger().info("[FAKE] PASS Org profiles v0-v5, script and startup actions, Leaves extensions and version checks");
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static void reject(java.lang.reflect.Method prepare, JsonObject profile, String reason) throws Exception {
        try {
            prepare.invoke(null, profile);
            throw new AssertionError("Accepted invalid profile " + reason);
        } catch (InvocationTargetException failure) {
            if (!(failure.getCause() instanceof RuntimeException)) throw failure;
        }
    }

    private static void check(boolean condition, String detail) {
        if (!condition) throw new AssertionError("Profile migration: " + detail);
    }
}
