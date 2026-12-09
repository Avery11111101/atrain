package com.avery.atrain.sign;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.UUID;

/**
 * ImageFrame 可選整合輔助類別（以反射安全查詢，避免編譯期硬依賴）。
 */
public final class ImageFrameHook {

    private ImageFrameHook() {}

    public static boolean isEnabled() {
        return Bukkit.getPluginManager().isPluginEnabled("ImageFrame");
    }

    /**
     * 檢查指定玩家是否已於 ImageFrame 建立過同名地圖畫。
     */
    public static boolean hasMapForPlayer(Player player, String mapName) {
        if (player == null || mapName == null || mapName.isBlank() || !isEnabled()) {
            return false;
        }
        Plugin imageFramePlugin = Bukkit.getPluginManager().getPlugin("ImageFrame");
        if (imageFramePlugin == null) {
            return false;
        }
        try {
            Object manager = resolveImageMapManager(imageFramePlugin);
            if (manager == null) {
                return false;
            }
            UUID playerId = player.getUniqueId();

            // 1. 嘗試 getFromCreator(UUID, String)
            Method byCreatorAndName = findMethod(manager.getClass(), "getFromCreator", UUID.class, String.class);
            if (byCreatorAndName != null) {
                Object map = byCreatorAndName.invoke(manager, playerId, mapName);
                if (map != null) {
                    return true;
                }
            }

            // 2. 嘗試 getFromCreator(UUID) 後比對名稱
            Method byCreator = findMethod(manager.getClass(), "getFromCreator", UUID.class);
            if (byCreator != null) {
                Object result = byCreator.invoke(manager, playerId);
                if (containsMapNamed(result, mapName, null)) {
                    return true;
                }
            }

            // 3. 回退掃描 getMaps()，比對建立者 UUID 與名稱
            Method getMaps = findMethod(manager.getClass(), "getMaps");
            if (getMaps != null) {
                Object maps = getMaps.invoke(manager);
                if (containsMapNamed(maps, mapName, playerId)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            // 反射查詢失敗時保持降級，交由指令執行階段處理
        }
        return false;
    }

    private static Object resolveImageMapManager(Plugin plugin) {
        Class<?> clazz = plugin.getClass();
        try {
            Field field = clazz.getField("imageMapManager");
            return field.get(plugin);
        } catch (Throwable ignored) {
        }
        try {
            Method method = clazz.getMethod("getImageMapManager");
            return method.invoke(plugin);
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Method findMethod(Class<?> clazz, String name, Class<?>... paramTypes) {
        try {
            return clazz.getMethod(name, paramTypes);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    private static boolean containsMapNamed(Object collectionObj, String targetName, UUID requiredCreator) {
        if (!(collectionObj instanceof Iterable<?> iterable)) {
            return false;
        }
        for (Object item : iterable) {
            if (item == null) continue;
            if (requiredCreator != null) {
                UUID creator = invokeUuidGetter(item, "getCreator");
                if (!requiredCreator.equals(creator)) continue;
            }
            String name = invokeStringGetter(item, "getName");
            if (name == null) {
                name = invokeStringGetter(item, "getImageName");
            }
            if (name != null && name.equalsIgnoreCase(targetName)) {
                return true;
            }
        }
        return false;
    }

    private static String invokeStringGetter(Object target, String methodName) {
        try {
            Method m = target.getClass().getMethod(methodName);
            Object v = m.invoke(target);
            return v instanceof String s ? s : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static UUID invokeUuidGetter(Object target, String methodName) {
        try {
            Method m = target.getClass().getMethod(methodName);
            Object v = m.invoke(target);
            return v instanceof UUID u ? u : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
