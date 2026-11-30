package myau.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import myau.Myau;
import myau.module.Module;
import myau.property.Property;
import myau.util.ChatUtil;
import myau.util.FileUtil;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;

public class Config {
    public static final File CONFIG_DIR = new File("./config/Myau/");
    public static Gson gson = new GsonBuilder().setPrettyPrinting().create();

    public final String name;
    public final File file;

    Config(String name) {
        this.name = sanitize(name);
        this.file = new File(CONFIG_DIR, this.name + ".json");
    }

    private boolean isProfileName() {
        return !name.equalsIgnoreCase("last-played") && !name.equalsIgnoreCase("recent-servers")
                && !name.equalsIgnoreCase("via") && !name.toLowerCase(java.util.Locale.ROOT).startsWith("clickgui-");
    }

    boolean canSave() {
        return isProfileName() && (!file.exists() || isProfile());
    }

    /**
     * Config names come from chat commands (and clickable chat components that servers can
     * send), so they are reduced to a safe file-name alphabet and never leave the config folder.
     */
    public static String sanitize(String name) {
        if (name == null) {
            return "default";
        }
        // Letters and digits of any script (Chinese names too), '_' and '-'. No dots, slashes or
        // spaces, so a name can never leave the folder or hide its extension.
        String cleaned = name.trim().replaceAll("[^\\p{L}\\p{N}_\\-]", "");
        if (cleaned.length() > 64) {
            cleaned = cleaned.substring(0, 64);
        }
        if (cleaned.isEmpty() || cleaned.equalsIgnoreCase("default")) {
            return "default";
        }
        // Device names Windows will not use as file names, whatever the extension.
        if (cleaned.matches("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])")) {
            cleaned = "_" + cleaned;
        }
        return cleaned;
    }

    boolean isProfile() {
        try {
            return readProfile() != null;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    boolean load(boolean deferred) {
        try {
            JsonObject profile = readProfile();
            if (profile == null) {
                if (!deferred) ChatUtil.sendFormatted(Myau.clientName + "Missing or invalid module config (&c&o" + file.getName() + "&r).");
                return false;
            }
            applyModules(profile, deferred);
        } catch (IOException | RuntimeException e) {
            Myau.LOGGER.warn("Could not load config {}", file.getName(), e);
            if (!deferred) ChatUtil.sendFormatted(Myau.clientName + "Config couldn't be loaded (&c&o" + file.getName() + "&r).");
            return false;
        }
        if (!deferred) ChatUtil.sendFormatted(Myau.clientName + "Config has been loaded (&a&o" + file.getName() + "&r)&r");
        return true;
    }

    /** Older partial profiles may contain only a key or a single module setting. */
    private JsonObject readProfile() throws IOException {
        if (!isProfileName() || !file.isFile()) return null;
        JsonElement parsed = new JsonParser().parse(FileUtil.readString(file));
        if (!parsed.isJsonObject()) return null;
        JsonObject root = parsed.getAsJsonObject();
        for (Module module : Myau.moduleManager.modules.values()) {
            JsonElement entry = root.get(module.getName());
            if (entry == null || !entry.isJsonObject()) continue;
            JsonObject obj = entry.getAsJsonObject();
            if (hasPrimitive(obj, "toggled") || hasPrimitive(obj, "key") || hasPrimitive(obj, "hidden")) return root;
            ArrayList<Property<?>> properties = Myau.propertyManager.properties.get(module.getClass());
            if (properties != null) {
                for (Property<?> property : properties) {
                    if (hasPrimitive(obj, property.getName())) return root;
                }
            }
        }
        return null;
    }

    private static boolean hasPrimitive(JsonObject obj, String key) {
        JsonElement value = obj.get(key);
        return value != null && value.isJsonPrimitive();
    }

    private void applyModules(JsonObject jsonObject, boolean deferred) {
        for (Module module : Myau.moduleManager.modules.values()) {
            JsonElement moduleObj = jsonObject.get(module.getName());
            if (moduleObj == null || !moduleObj.isJsonObject()) {
                continue;
            }
            JsonObject object = moduleObj.getAsJsonObject();

            ArrayList<Property<?>> list = Myau.propertyManager.properties.get(module.getClass());
            if (list != null) {
                for (Property<?> property : list) {
                    if (!object.has(property.getName())) {
                        continue;
                    }
                    try {
                        if (!property.read(object)) {
                            Myau.LOGGER.warn("Rejected out-of-range value for {}.{}", module.getName(), property.getName());
                        }
                    } catch (Exception e) {
                        Myau.LOGGER.warn("Failed to load property {} for module {}", property.getName(), module.getName());
                    }
                }
            }

            JsonElement toggled = object.get("toggled");
            if (toggled != null && toggled.isJsonPrimitive()) {
                if (deferred) {
                    module.setEnabledDeferred(toggled.getAsBoolean());
                } else {
                    module.setEnabled(toggled.getAsBoolean());
                }
            }
            JsonElement key = object.get("key");
            if (key != null && key.isJsonPrimitive()) {
                // 正常保存的是 LWJGL 键码；外来 / 手改的配置可能写成键名（如 "X"）。解析不了就保持原键位，
                // 不能抛出——一抛就会中断整个循环，后面的模块全部读不到，再被自动保存覆盖成默认值。
                int code;
                try {
                    code = key.getAsInt();
                } catch (NumberFormatException e) {
                    code = org.lwjgl.input.Keyboard.getKeyIndex(key.getAsString().trim().toUpperCase(java.util.Locale.ROOT));
                    if (code == org.lwjgl.input.Keyboard.KEY_NONE) {
                        Myau.LOGGER.warn("Unknown key '{}' for module {}", key.getAsString(), module.getName());
                        code = module.getKey();
                    }
                }
                module.setKey(code);
            }
            JsonElement hidden = object.get("hidden");
            if (hidden != null && hidden.isJsonPrimitive()) {
                module.setHidden(hidden.getAsBoolean());
            }
        }
    }

    /** @param quiet no chat message on success (auto-save) */
    boolean save(boolean quiet) {
        try {
            JsonObject object = new JsonObject();
            for (Module module : Myau.moduleManager.modules.values()) {
                JsonObject moduleObject = new JsonObject();
                moduleObject.addProperty("toggled", module.isEnabled());
                moduleObject.addProperty("key", module.getKey());
                moduleObject.addProperty("hidden", module.isHidden());

                ArrayList<Property<?>> list = Myau.propertyManager.properties.get(module.getClass());
                if (list != null) {
                    for (Property<?> property : list) {
                        try {
                            property.write(moduleObject);
                        } catch (Exception e) {
                            Myau.LOGGER.warn("Failed to save property {} for module {}", property.getName(), module.getName());
                        }
                    }
                }
                object.add(module.getName(), moduleObject);
            }
            FileUtil.writeAtomic(file, gson.toJson(object));
            if (!quiet) ChatUtil.sendFormatted(String.format("%sConfig has been saved (&a&o%s&r)&r", Myau.clientName, file.getName()));
            return true;
        } catch (IOException e) {
            Myau.LOGGER.error("Error saving config {}", file.getName(), e);
            ChatUtil.sendFormatted(String.format("%sConfig couldn't be saved (&c&o%s&r)&r", Myau.clientName, file.getName()));
            return false;
        }
    }
}
