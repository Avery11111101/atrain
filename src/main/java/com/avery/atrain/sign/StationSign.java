package com.avery.atrain.sign;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

/**
 * 已綁定的車站告示牌資料模型。
 */
public class StationSign {

    private final String world;
    private final int x;
    private final int y;
    private final int z;
    private String stopId;
    private SignDirectionMode directionMode;

    public StationSign(String world, int x, int y, int z, String stopId, SignDirectionMode directionMode) {
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.stopId = stopId;
        this.directionMode = directionMode != null ? directionMode : SignDirectionMode.AUTO;
    }

    public String getWorld() {
        return world;
    }

    public int getX() {
        return x;
    }

    public int getY() {
        return y;
    }

    public int getZ() {
        return z;
    }

    public String getStopId() {
        return stopId;
    }

    public void setStopId(String stopId) {
        this.stopId = stopId;
    }

    public SignDirectionMode getDirectionMode() {
        return directionMode;
    }

    public void setDirectionMode(SignDirectionMode directionMode) {
        this.directionMode = directionMode != null ? directionMode : SignDirectionMode.AUTO;
    }

    /**
     * 取得座標唯一鍵（格式：{@code world:x:y:z}）。
     */
    public String getLocationKey() {
        return locationKey(world, x, y, z);
    }

    /**
     * 依指定世界與整數座標建立位置鍵。
     */
    public static String locationKey(String world, int x, int y, int z) {
        return world + ":" + x + ":" + y + ":" + z;
    }

    /**
     * 依 Bukkit {@link Location} 建立位置鍵；座標或世界無效時回傳 {@code null}。
     */
    public static String locationKey(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return null;
        }
        return locationKey(loc.getWorld().getName(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }

    /**
     * 轉換為 Bukkit {@link Location}；若所屬世界未載入則回傳 {@code null}。
     */
    public Location toLocation() {
        World w = Bukkit.getWorld(world);
        return w != null ? new Location(w, x, y, z) : null;
    }
}
