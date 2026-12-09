package com.avery.atrain.model;

import com.avery.atrain.util.RailUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

import com.avery.atrain.util.BlockCoords;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 虛擬路線站點：金磚上鋪軌道即月台；站點資訊改為站在金磚上查看 */
public class Stop {
    private String id;
    private String displayName;
    /** 英文站名（選填；看板生圖時若為空則不顯示） */
    private String englishName = "";
    private String world;
    /** 金磚座標（打包 long，避免高頻 contains 時的字串分配） */
    private final Set<Long> goldBlockKeys = new LinkedHashSet<>();
    /** 鑽石塊座標（資訊顯示用） */
    private final Set<Long> displayBlockKeys = new LinkedHashSet<>();
    private int dwellTimeTicks = 80;
    /** 資訊顯示：上一站（純文字，與路線無關） */
    private String infoPrev = "-";
    /** 資訊顯示：下一站（純文字，與路線無關） */
    private String infoNext = "-";
    /** 重點站ID集合（轉乘/主要目的地提示，雙向連通） */
    private final Set<String> keyStations = new LinkedHashSet<>();
    /** 行駛方向（如：北上、南下、東向） */
    private String keyDirection = "-";
    /** 管理員專用備註（僅管理員看得到） */
    private String adminInfo = "";
    /** 用於自動顯示上下站的路線 ID（可選，預設取第一條所屬路線） */
    private String displayLineId;
    /** 站在回程月台時用於顯示上下站的路線 ID */
    private String returnLineId;
    /** 回程月台金磚座標（其餘金磚視為去程月台） */
    private final Set<Long> returnGoldBlockKeys = new LinkedHashSet<>();
    private List<String> lineIds = new ArrayList<>();
    /** 各路線由此站發車到下一站的行駛秒數（lineId -> 秒） */
    private final Map<String, Integer> lineTravelSeconds = new HashMap<>();
    /** 車站擁有者 UUID（null 代表公有/系統車站） */
    private UUID ownerUuid;
    /** 車站擁有者名稱 */
    private String ownerName = "";
    /** 是否開放所有玩家存取 */
    private boolean publicAccess = true;
    /** 私人車站白名單玩家 UUID */
    private final Set<UUID> allowedPlayers = new LinkedHashSet<>();
    public static final double MAX_FARE = 1_000_000_000.0;

    /** 票價計費模式 */
    private FareMode fareMode = FareMode.FREE;
    /** 固定票價金額 */
    private double flatFare = 0.0;
    /** 按距離計費每格單價 */
    private double farePerBlock = 0.0;
    /** 站點專屬 SVG/PNG 看板樣式設定（未設定項目一律維持 auto 預設模板） */
    private SignboardSettings signboardSettings = new SignboardSettings();

    public Stop() {}

    public Stop(String id, String displayName, String world) {
        this.id = id;
        this.displayName = displayName;
        this.world = world;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getEnglishName() { return englishName != null ? englishName : ""; }
    public void setEnglishName(String englishName) { this.englishName = englishName != null ? englishName.trim() : ""; }
    public String getWorld() { return world; }
    public void setWorld(String world) { this.world = world; }
    public List<String> getGoldBlocks() {
        List<String> out = new ArrayList<>(goldBlockKeys.size());
        for (long packed : goldBlockKeys) out.add(BlockCoords.toDataString(packed));
        return out;
    }

    public void setGoldBlocks(List<String> goldBlocks) {
        goldBlockKeys.clear();
        if (goldBlocks == null) return;
        for (String key : goldBlocks) {
            long packed = BlockCoords.fromDataString(key);
            if (BlockCoords.isValid(packed)) goldBlockKeys.add(packed);
        }
    }

    public List<String> getDisplayBlocks() {
        List<String> out = new ArrayList<>(displayBlockKeys.size());
        for (long packed : displayBlockKeys) out.add(BlockCoords.toDataString(packed));
        return out;
    }

    public void setDisplayBlocks(List<String> displayBlocks) {
        displayBlockKeys.clear();
        if (displayBlocks == null) return;
        for (String key : displayBlocks) {
            long packed = BlockCoords.fromDataString(key);
            if (BlockCoords.isValid(packed)) displayBlockKeys.add(packed);
        }
    }
    public int getDwellTimeTicks() { return dwellTimeTicks; }
    public void setDwellTimeTicks(int dwellTimeTicks) { this.dwellTimeTicks = Math.max(0, dwellTimeTicks); }
    public String getInfoPrev() { return infoPrev != null && !infoPrev.isBlank() ? infoPrev : "-"; }
    public void setInfoPrev(String infoPrev) { this.infoPrev = infoPrev; }
    public String getInfoNext() { return infoNext != null && !infoNext.isBlank() ? infoNext : "-"; }
    public void setInfoNext(String infoNext) { this.infoNext = infoNext; }
    public Set<String> getKeyStations() { return keyStations; }
    public void setKeyStations(List<String> stations) {
        keyStations.clear();
        if (stations != null) keyStations.addAll(stations);
    }
    public void addKeyStation(String stopId) {
        if (stopId != null) keyStations.add(stopId);
    }
    public void removeKeyStation(String stopId) {
        if (stopId != null) keyStations.remove(stopId);
    }
    public boolean hasKeyStation(String stopId) {
        return stopId != null && keyStations.contains(stopId);
    }
    public String getKeyDirection() { return blankToDash(keyDirection); }
    public void setKeyDirection(String keyDirection) { this.keyDirection = keyDirection; }
    public String getAdminInfo() { return adminInfo != null ? adminInfo : ""; }
    public void setAdminInfo(String adminInfo) { this.adminInfo = adminInfo; }
    public boolean hasKeyInfo() {
        return !keyStations.isEmpty() || !"-".equals(getKeyDirection());
    }
    public List<String> getLineIds() { return lineIds; }
    public String getDisplayLineId() { return displayLineId; }
    public void setDisplayLineId(String displayLineId) { this.displayLineId = displayLineId; }
    public String getReturnLineId() { return returnLineId; }
    public void setReturnLineId(String returnLineId) { this.returnLineId = returnLineId; }
    public List<String> getReturnGoldBlocks() {
        List<String> out = new ArrayList<>(returnGoldBlockKeys.size());
        for (long packed : returnGoldBlockKeys) out.add(BlockCoords.toDataString(packed));
        return out;
    }

    public void setReturnGoldBlocks(List<String> keys) {
        returnGoldBlockKeys.clear();
        if (keys == null) return;
        for (String key : keys) {
            long packed = BlockCoords.fromDataString(key);
            if (BlockCoords.isValid(packed)) returnGoldBlockKeys.add(packed);
        }
    }

    public boolean hasAnyGoldBlock() {
        return !goldBlockKeys.isEmpty();
    }

    public boolean ownsGoldKey(String key) {
        long packed = BlockCoords.fromDataString(key);
        if (!BlockCoords.isValid(packed)) return false;
        return goldBlockKeys.contains(packed) || returnGoldBlockKeys.contains(packed);
    }

    public boolean removeGoldKey(String key) {
        long packed = BlockCoords.fromDataString(key);
        if (!BlockCoords.isValid(packed)) return false;
        return goldBlockKeys.remove(packed) | returnGoldBlockKeys.remove(packed);
    }

    public void addReturnGoldKey(String key) {
        long packed = BlockCoords.fromDataString(key);
        if (BlockCoords.isValid(packed)) returnGoldBlockKeys.add(packed);
    }

    /** 玩家是否站在去程月台 */
    public boolean isOnForwardPlatform(Location loc) {
        if (loc == null || loc.getWorld() == null || !loc.getWorld().getName().equals(world)) return false;
        return isOnPlatformGoldPacked(loc, true);
    }

    /** 玩家是否站在回程月台（與去程月台共用鐵軌向下掃描，避免站在軌道上時誤判） */
    public boolean isReturnPlatformAt(Location loc) {
        if (loc == null || loc.getWorld() == null || !loc.getWorld().getName().equals(world)) return false;
        if (returnGoldBlockKeys.isEmpty()) return false;
        return isOnPlatformGoldPacked(loc, false);
    }

    /** 玩家是否站在回程月台 */
    public boolean isOnReturnPlatform(Location loc) {
        return isReturnPlatformAt(loc);
    }

    /** 是否僅站在回程月台（去程優先，與移動方向判定一致） */
    public boolean isOnReturnPlatformOnly(Location loc) {
        return isReturnPlatformAt(loc) && !isOnForwardPlatform(loc);
    }

    /**
     * 判斷指定位置是否屬於或較靠近回程月台（供看板生圖自動判定去/回程使用）。
     * 若未設定回程金磚，一律回傳 false；若未直接踩在金磚上，則比較與去程／回程金磚的最短距離。
     */
    public boolean isCloserToReturnPlatform(Location loc) {
        if (loc == null || loc.getWorld() == null || !loc.getWorld().getName().equals(world)) return false;
        if (returnGoldBlockKeys.isEmpty()) return false;
        if (isOnReturnPlatformOnly(loc)) return true;
        if (isOnForwardPlatform(loc)) return false;

        double minForwardDistSq = Double.MAX_VALUE;
        for (long packed : goldBlockKeys) {
            if (returnGoldBlockKeys.contains(packed)) continue;
            double dx = (BlockCoords.unpackX(packed) + 0.5) - loc.getX();
            double dy = (BlockCoords.unpackY(packed) + 1.0) - loc.getY();
            double dz = (BlockCoords.unpackZ(packed) + 0.5) - loc.getZ();
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq < minForwardDistSq) minForwardDistSq = distSq;
        }

        double minReturnDistSq = Double.MAX_VALUE;
        for (long packed : returnGoldBlockKeys) {
            double dx = (BlockCoords.unpackX(packed) + 0.5) - loc.getX();
            double dy = (BlockCoords.unpackY(packed) + 1.0) - loc.getY();
            double dz = (BlockCoords.unpackZ(packed) + 0.5) - loc.getZ();
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq < minReturnDistSq) minReturnDistSq = distSq;
        }

        return minReturnDistSq < minForwardDistSq;
    }

    /** 依行駛方向取得月台鐵軌上的礦車停靠點 */
    public Location getRailLocation(TravelDirection direction) {
        World w = Bukkit.getWorld(world);
        if (w == null) return null;
        List<String> keys = getPlatformGoldBlocks(direction);
        if (keys.isEmpty()) return null;
        for (String k : keys) {
            Location rail = railLocationForGoldKey(w, k);
            if (rail != null) return rail;
        }
        return null;
    }

    /** 取得指定方向月台所使用的金磚座標鍵清單 */
    public List<String> getPlatformGoldBlocks(TravelDirection direction) {
        return direction == TravelDirection.REVERSE && !returnGoldBlockKeys.isEmpty()
                ? getReturnGoldBlocks()
                : forwardGoldKeys();
    }

    /** 計算指定方向月台金磚群的幾何中心所對應之軌道座標（單顆金磚即為該金磚正中間） */
    public Location getPlatformCenterRailLocation(TravelDirection direction) {
        if (Bukkit.getServer() == null) return getRailLocation(direction);
        World w = Bukkit.getWorld(world);
        if (w == null) return null;
        List<String> keys = getPlatformGoldBlocks(direction);
        if (keys.isEmpty()) return null;
        if (keys.size() == 1) {
            return railLocationForGoldKey(w, keys.get(0));
        }
        double sumX = 0, sumY = 0, sumZ = 0;
        int count = 0;
        for (String k : keys) {
            int[] p = parseKey(k);
            if (p == null) continue;
            sumX += p[0] + 0.5;
            sumY += p[1] + 1.0;
            sumZ += p[2] + 0.5;
            count++;
        }
        if (count == 0) return getRailLocation(direction);
        Location avg = new Location(w, sumX / count, sumY / count, sumZ / count);
        if (w.isChunkLoaded(avg.getBlockX() >> 4, avg.getBlockZ() >> 4)) {
            Block nearest = RailUtil.findNearestRailBlock(avg, 3);
            if (nearest != null) {
                Location railPos = RailUtil.cartPositionOnRail(nearest);
                if (railPos != null) return railPos;
            }
        }
        Location fallback = getRailLocation(direction);
        return fallback != null ? fallback : avg;
    }

    /** 判斷座標是否位於指定方向月台金磚所屬的軌道上（若無獨立回程月台則相容全站金磚） */
    public boolean containsPlatformRail(Location loc, TravelDirection direction) {
        if (loc == null || loc.getWorld() == null || !loc.getWorld().getName().equals(world)) {
            return false;
        }
        if (direction == null || returnGoldBlockKeys.isEmpty()) {
            return containsRail(loc);
        }
        return isOnPlatformGoldPacked(loc, direction == TravelDirection.FORWARD);
    }

    private List<String> forwardGoldKeys() {
        List<String> forward = new ArrayList<>();
        for (long packed : goldBlockKeys) {
            if (!returnGoldBlockKeys.contains(packed)) forward.add(BlockCoords.toDataString(packed));
        }
        if (forward.isEmpty()) return getGoldBlocks();
        return forward;
    }

    private boolean isOnPlatformGoldPacked(Location loc, boolean forwardOnly) {
        if (goldBlockKeys.isEmpty()) return false;
        int x = loc.getBlockX(), y = loc.getBlockY(), z = loc.getBlockZ();
        if (matchesPlatformPacked(BlockCoords.pack(x, y, z), forwardOnly)
                || matchesPlatformPacked(BlockCoords.pack(x, y - 1, z), forwardOnly)) {
            return true;
        }
        Block rail = RailUtil.findRailBlock(loc);
        if (rail != null) {
            Block below = rail.getRelative(BlockFace.DOWN);
            for (int d = 0; d <= 4; d++) {
                if (matchesPlatformPacked(BlockCoords.pack(below.getX(), below.getY(), below.getZ()), forwardOnly)) {
                    return true;
                }
                below = below.getRelative(BlockFace.DOWN);
            }
        }
        return false;
    }

    private boolean matchesPlatformPacked(long packed, boolean forwardOnly) {
        if (!forwardOnly) {
            return returnGoldBlockKeys.contains(packed);
        }
        if (!goldBlockKeys.contains(packed)) return false;
        if (returnGoldBlockKeys.isEmpty() || returnGoldBlockKeys.size() >= goldBlockKeys.size()) {
            return true;
        }
        return !returnGoldBlockKeys.contains(packed);
    }

    private Location railLocationForGoldKey(World w, String goldKey) {
        int[] p = parseKey(goldKey);
        if (p == null) return null;
        Block gold = w.getBlockAt(p[0], p[1], p[2]);
        Block above = gold.getRelative(BlockFace.UP);
        if (RailUtil.isRailMaterial(above.getType())) {
            return RailUtil.cartPositionOnRail(above);
        }
        for (int dy = 1; dy <= 3; dy++) {
            Block up = gold.getRelative(0, dy, 0);
            if (RailUtil.isRailMaterial(up.getType())) {
                return RailUtil.cartPositionOnRail(up);
            }
        }
        Block nearest = RailUtil.findNearestRailBlock(
                new Location(w, p[0] + 0.5, p[1] + 1.0, p[2] + 0.5), 3);
        if (nearest != null) return RailUtil.cartPositionOnRail(nearest);
        return new Location(w, p[0] + 0.5, p[1] + 1.0, p[2] + 0.5);
    }

    private static String blankToDash(String value) {
        return value != null && !value.isBlank() ? value : "-";
    }
    public void setLineIds(List<String> lineIds) { this.lineIds = lineIds != null ? lineIds : new ArrayList<>(); }

    public Map<String, Integer> getLineTravelSeconds() { return lineTravelSeconds; }

    public void setLineTravelSeconds(Map<String, Integer> map) {
        lineTravelSeconds.clear();
        if (map != null) lineTravelSeconds.putAll(map);
    }

    /** 由此站沿指定路線到下一站的行駛秒數；未設則用預設值 */
    public int getTravelSecondsToNext(String lineId, int defaultSeconds) {
        if (lineId == null) return defaultSeconds;
        Integer v = lineTravelSeconds.get(lineId);
        return v != null && v > 0 ? v : defaultSeconds;
    }

    public void setTravelSecondsToNext(String lineId, int seconds) {
        if (lineId == null) return;
        lineTravelSeconds.put(lineId, Math.max(5, Math.min(seconds, 600)));
    }

    public UUID getOwnerUuid() { return ownerUuid; }
    public void setOwnerUuid(UUID ownerUuid) { this.ownerUuid = ownerUuid; }
    public String getOwnerName() { return ownerName != null ? ownerName : ""; }
    public void setOwnerName(String ownerName) { this.ownerName = ownerName != null ? ownerName : ""; }
    public boolean isPublicAccess() { return publicAccess; }
    public void setPublicAccess(boolean publicAccess) { this.publicAccess = publicAccess; }
    public Set<UUID> getAllowedPlayers() { return allowedPlayers; }

    public void addAllowedPlayer(UUID uuid) {
        if (uuid != null) allowedPlayers.add(uuid);
    }

    public void removeAllowedPlayer(UUID uuid) {
        if (uuid != null) allowedPlayers.remove(uuid);
    }

    public boolean isAllowed(UUID uuid) {
        return uuid != null && allowedPlayers.contains(uuid);
    }

    public FareMode getFareMode() { return fareMode; }
    public void setFareMode(FareMode fareMode) { this.fareMode = fareMode != null ? fareMode : FareMode.FREE; }
    public double getFlatFare() { return flatFare; }
    public void setFlatFare(double flatFare) { this.flatFare = sanitizeFare(flatFare); }
    public double getFarePerBlock() { return farePerBlock; }
    public void setFarePerBlock(double farePerBlock) { this.farePerBlock = sanitizeFare(farePerBlock); }

    private static double sanitizeFare(double value) {
        if (!Double.isFinite(value) || value <= 0.0) {
            return 0.0;
        }
        return Math.min(value, MAX_FARE);
    }

    public boolean isOwnedBy(UUID uuid) {
        return uuid != null && uuid.equals(ownerUuid);
    }

    public boolean canAccess(UUID uuid, boolean isAdmin) {
        if (isAdmin || publicAccess) return true;
        if (uuid == null) return false;
        return isOwnedBy(uuid) || isAllowed(uuid);
    }

    public static String key(int x, int y, int z) {
        return x + "," + y + "," + z;
    }

    public static int[] parseKey(String key) {
        String[] p = key.split(",");
        if (p.length != 3) return null;
        try {
            return new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public boolean hasGoldBlock(int x, int y, int z) {
        return goldBlockKeys.contains(BlockCoords.pack(x, y, z));
    }

    public boolean hasDisplayBlock(int x, int y, int z) {
        return displayBlockKeys.contains(BlockCoords.pack(x, y, z));
    }

    public boolean containsDisplay(Location loc) {
        if (loc == null || loc.getWorld() == null || !loc.getWorld().getName().equals(world)) return false;
        return hasDisplayBlock(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }

    /** 玩家站立位置是否應顯示站點資訊（金磚月台，含站在軌道上） */
    public boolean containsInfoLocation(Location loc) {
        if (loc == null || loc.getWorld() == null || !loc.getWorld().getName().equals(world)) return false;
        return isOnForwardPlatform(loc) || isReturnPlatformAt(loc);
    }

    public boolean hasReturnGoldBlock(int x, int y, int z) {
        return returnGoldBlockKeys.contains(BlockCoords.pack(x, y, z));
    }

    public boolean containsRail(Location loc) {
        if (loc == null || loc.getWorld() == null || !loc.getWorld().getName().equals(world)) return false;
        int x = loc.getBlockX(), y = loc.getBlockY(), z = loc.getBlockZ();
        if (hasGoldBlock(x, y - 1, z) || hasReturnGoldBlock(x, y - 1, z)) return true;
        if (hasGoldBlock(x, y, z) || hasReturnGoldBlock(x, y, z)) return true;
        org.bukkit.block.Block rail = com.avery.atrain.util.RailUtil.findRailBlock(loc);
        if (rail != null) {
            org.bukkit.block.Block below = rail.getRelative(org.bukkit.block.BlockFace.DOWN);
            if (hasGoldBlock(below.getX(), below.getY(), below.getZ())
                    || hasReturnGoldBlock(below.getX(), below.getY(), below.getZ())) return true;
            for (int d = 2; d <= 4; d++) {
                below = below.getRelative(org.bukkit.block.BlockFace.DOWN);
                if (hasGoldBlock(below.getX(), below.getY(), below.getZ())
                        || hasReturnGoldBlock(below.getX(), below.getY(), below.getZ())) return true;
            }
        }
        return false;
    }

    /** 去程月台鐵軌位置（相容舊 API） */
    public Location getPrimaryRailLocation() {
        return getRailLocation(TravelDirection.FORWARD);
    }

    public void addGoldBlock(int x, int y, int z) {
        goldBlockKeys.add(BlockCoords.pack(x, y, z));
    }

    public void addDisplayBlock(int x, int y, int z) {
        displayBlockKeys.add(BlockCoords.pack(x, y, z));
    }

    public SignboardSettings getSignboardSettings() {
        if (signboardSettings == null) signboardSettings = new SignboardSettings();
        return signboardSettings;
    }

    public void setSignboardSettings(SignboardSettings signboardSettings) {
        this.signboardSettings = signboardSettings != null ? signboardSettings : new SignboardSettings();
    }

    public Set<Location> getGoldLocations(World w) {
        Set<Location> out = new HashSet<>();
        if (w == null) return out;
        for (long packed : goldBlockKeys) {
            out.add(new Location(w, BlockCoords.unpackX(packed), BlockCoords.unpackY(packed), BlockCoords.unpackZ(packed)));
        }
        return out;
    }
}
