package com.avery.atrain.util;

import com.avery.atrain.model.Line;
import com.avery.atrain.model.RoutePoint;
import com.avery.atrain.model.Stop;
import com.avery.atrain.model.TravelDirection;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;

/**
 * 站點間路徑取樣：沿真實鐵軌 BFS，加密後每點吸附軌道高度，避免空中直線飛行。
 */
public final class RailPathSampler {

    private static final double DENSIFY_STEP = 0.35;

    private RailPathSampler() {}

    public static List<Location> betweenStops(Stop from, Stop to, com.avery.atrain.manager.RouteManager routeManager) {
        return betweenStops(from, to, routeManager, com.avery.atrain.model.TravelDirection.FORWARD);
    }

    public static List<Location> betweenStops(Stop from, Stop to, com.avery.atrain.manager.RouteManager routeManager,
                                              com.avery.atrain.model.TravelDirection direction) {
        Location start = snapToRail(from.getRailLocation(direction));
        Location end = snapToRail(to.getRailLocation(direction));
        if (start == null || end == null) return List.of();

        List<Location> raw = null;

        if (routeManager != null && from != null && to != null) {
            List<Location> locs = routeManager.getRouteLocations(from.getId(), to.getId());
            if (locs != null && !locs.isEmpty()) {
                raw = locs;
            }
        }
        if (raw == null || raw.size() < 2) {
            raw = bfsAlongRails(start, end, 4096);
        }
        if (raw == null || raw.size() < 2) {
            raw = walkTowardTarget(start, end, 4096);
        }
        if (raw == null || raw.size() < 2) {
            raw = List.of(start, end);
        }

        return densifyAndSnap(raw);
    }

    /** 進站延伸後之路徑與目標月台金磚正中間弧長 */
    public record PlatformStopTarget(List<Location> path, double centerDistance, double totalLength) {}

    /**
     * 沿進站方向將路徑終點延伸至目標站點金塊的最前端，讓多節車廂編組停靠時能盡可能全部落在月台金塊內。
     */
    public static List<Location> extendToPlatformEnd(List<Location> path, Stop targetStop) {
        return extendAlongPlatform(path, targetStop, null, 0.0, true);
    }

    /**
     * 建立停靠站點的完整月台區段路徑：從 {@code betweenStops(stop, nextStop)} 的起點出發方向往反方向
     * 延伸走完整個月台金磚區段並加上後方緩衝軌道，確保不論 {@code stop.getRailLocation(direction)}
     * 位於月台哪一端，都能精準計算整排金磚正中間並讓多節車廂沿真實鐵軌置中停靠。
     */
    public static PlatformStopTarget buildPlatformSpanPath(
            Stop stop, Stop nextStop, com.avery.atrain.manager.RouteManager routeManager,
            TravelDirection direction, double backBufferBlocks) {
        if (stop == null || nextStop == null) {
            return new PlatformStopTarget(List.of(), Double.NaN, 0.0);
        }
        List<Location> departPath = betweenStops(stop, nextStop, routeManager, direction);
        return buildPlatformSpanFromDepartPath(departPath, stop, direction, backBufferBlocks);
    }

    public static PlatformStopTarget buildPlatformSpanFromDepartPath(
            List<Location> departPath, Stop stop, TravelDirection direction, double backBufferBlocks) {
        if (departPath == null || departPath.size() < 2 || stop == null) {
            return new PlatformStopTarget(departPath != null ? departPath : List.of(), Double.NaN,
                    totalLength(departPath));
        }

        List<Location> backPrefix = collectPlatformBackwardPrefix(
                departPath, stop, direction, Math.max(0.0, backBufferBlocks));
        List<Location> combined;
        if (!backPrefix.isEmpty()) {
            List<Location> merged = new ArrayList<>(backPrefix.size() + departPath.size());
            merged.addAll(backPrefix);
            merged.addAll(departPath);
            combined = densifyAndSnap(merged);
        } else {
            combined = departPath;
        }

        double total = totalLength(combined);
        double centerDist = findPlatformCenterDistance(combined, stop, direction);
        return new PlatformStopTarget(combined, centerDist, total);
    }

    private static List<Location> collectPlatformBackwardPrefix(
            List<Location> departPath, Stop stop, TravelDirection direction, double backBufferBlocks) {
        if (departPath == null || departPath.size() < 2 || stop == null) {
            return List.of();
        }
        Location start = departPath.get(0);
        if (start == null || start.getWorld() == null) {
            return List.of();
        }
        World world = start.getWorld();
        if (!world.isChunkLoaded(start.getBlockX() >> 4, start.getBlockZ() >> 4)) {
            return List.of();
        }
        Vector backDir = null;
        for (int i = 1; i < departPath.size(); i++) {
            Location next = departPath.get(i);
            if (next != null && Objects.equals(next.getWorld(), world)) {
                Vector diff = start.toVector().subtract(next.toVector());
                diff.setY(0);
                if (diff.lengthSquared() > 1e-4) {
                    backDir = diff.normalize();
                    break;
                }
            }
        }
        if (backDir == null) {
            return List.of();
        }

        Block currentRail = RailUtil.findRailBlock(start);
        if (currentRail == null) {
            currentRail = RailUtil.findNearestRailBlock(start, 1);
        }
        if (currentRail == null) {
            return List.of();
        }

        Set<String> visited = new HashSet<>();
        String startKey = RailUtil.blockKey(currentRail);
        if (startKey != null) visited.add(startKey);
        for (int i = 1; i < Math.min(departPath.size(), 12); i++) {
            Location aheadLoc = departPath.get(i);
            Block aheadRail = RailUtil.findRailBlock(aheadLoc);
            if (aheadRail != null) {
                String aheadKey = RailUtil.blockKey(aheadRail);
                if (aheadKey != null) visited.add(aheadKey);
            }
        }

        List<Location> backward = new ArrayList<>();
        boolean enteredPlatform = matchesPlatform(stop, start, direction);
        double bufferWalked = 0.0;
        Vector dir = backDir;

        for (int step = 0; step < 64; step++) {
            Block nextRail = findNextPlatformRail(currentRail, dir, stop, direction, visited);
            if (nextRail == null) break;
            if (!world.isChunkLoaded(nextRail.getX() >> 4, nextRail.getZ() >> 4)) break;
            String nextKey = RailUtil.blockKey(nextRail);
            if (nextKey == null || !visited.add(nextKey)) break;

            Location curLoc = RailUtil.cartPositionOnRail(currentRail);
            Location nextLoc = RailUtil.cartPositionOnRail(nextRail);
            boolean onPlatform = matchesPlatform(stop, nextLoc, direction);
            if (!onPlatform) {
                if (enteredPlatform) {
                    if (bufferWalked >= backBufferBlocks) {
                        break;
                    }
                    bufferWalked += curLoc.distance(nextLoc);
                } else if (step >= 6) {
                    break;
                }
            } else {
                enteredPlatform = true;
                bufferWalked = 0.0;
            }

            Vector stepDir = nextLoc.toVector().subtract(curLoc.toVector());
            stepDir.setY(0);
            if (stepDir.lengthSquared() > 1e-4) {
                dir = stepDir.normalize();
            }
            backward.add(nextLoc);
            currentRail = nextRail;
        }

        if (backward.isEmpty()) {
            return List.of();
        }
        java.util.Collections.reverse(backward);
        return backward;
    }

    /** 判斷指定座標所在區塊是否已載入 */
    public static boolean isLocationChunkLoaded(Location loc) {
        if (loc == null || loc.getWorld() == null) return false;
        return loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4);
    }

    /**
     * 建立進站停靠路徑：沿進站方向走完整個目標月台金磚區段並額外延伸前方緩衝軌道，
     * 同時計算出該月台金磚區段正中間在路徑上的弧長距離，供單輛或多輛列車居中停靠使用。
     */
    public static PlatformStopTarget buildArrivalPlatformPath(
            List<Location> path, Stop targetStop, TravelDirection direction, double extraBufferBlocks) {
        if (path == null || path.size() < 2) {
            return new PlatformStopTarget(path, 0.0, totalLength(path));
        }
        Location end = path.get(path.size() - 1);
        List<Location> extended;
        if (isLocationChunkLoaded(end)) {
            extended = extendAlongPlatform(
                    path, targetStop, direction, Math.max(0.0, extraBufferBlocks), false);
        } else {
            extended = extendUnloadedArrivalPath(
                    path, targetStop, direction, Math.max(0.0, extraBufferBlocks));
        }
        double total = totalLength(extended);
        double centerDist = findPlatformCenterDistance(extended, targetStop, direction);
        if (Double.isNaN(centerDist)) {
            centerDist = total;
        }
        return new PlatformStopTarget(extended, centerDist, total);
    }

    /**
     * 發車時若目的地月台區塊尚未載入，依據記憶體中已儲存的該方向金磚座標沿進站方向推算延伸長度，
     * 避免抵達距計算先落單在首顆金磚（待列車接近、區塊載入後仍會再以真實軌道重新精煉）。
     */
    private static List<Location> extendUnloadedArrivalPath(
            List<Location> path, Stop targetStop, TravelDirection direction, double extraBufferBlocks) {
        if (path == null || path.size() < 2 || targetStop == null) {
            return path;
        }
        Location end = path.get(path.size() - 1);
        if (end == null || end.getWorld() == null) {
            return path;
        }
        Vector dir = null;
        for (int i = path.size() - 2; i >= 0; i--) {
            Location prev = path.get(i);
            if (prev != null && Objects.equals(prev.getWorld(), end.getWorld())) {
                Vector diff = end.toVector().subtract(prev.toVector());
                diff.setY(0);
                if (diff.lengthSquared() > 1e-4) {
                    dir = diff.normalize();
                    break;
                }
            }
        }
        if (dir == null) {
            return path;
        }

        double maxForwardProj = 0.0;
        for (String key : targetStop.getPlatformGoldBlocks(direction)) {
            int[] p = Stop.parseKey(key);
            if (p == null) continue;
            double proj = (p[0] + 0.5 - end.getX()) * dir.getX()
                    + (p[2] + 0.5 - end.getZ()) * dir.getZ();
            if (proj > maxForwardProj) {
                maxForwardProj = proj;
            }
        }
        double totalExtend = maxForwardProj + Math.max(0.0, extraBufferBlocks);
        if (totalExtend < 0.25) {
            return path;
        }

        List<Location> extended = new ArrayList<>(path);
        int steps = Math.max(1, (int) Math.ceil(totalExtend / DENSIFY_STEP));
        for (int s = 1; s <= steps; s++) {
            double dist = Math.min(totalExtend, s * DENSIFY_STEP);
            extended.add(new Location(
                    end.getWorld(),
                    end.getX() + dir.getX() * dist,
                    end.getY(),
                    end.getZ() + dir.getZ() * dist));
        }
        return extended;
    }

    private static List<Location> extendAlongPlatform(
            List<Location> path, Stop targetStop, TravelDirection direction,
            double extraBufferBlocks, boolean trimToPlatformEnd) {
        if (path == null || path.size() < 2 || targetStop == null) {
            return path;
        }
        Location end = path.get(path.size() - 1);
        if (end == null || end.getWorld() == null) {
            return path;
        }
        World world = end.getWorld();
        if (!world.isChunkLoaded(end.getBlockX() >> 4, end.getBlockZ() >> 4)) {
            return path;
        }
        Vector dir = null;
        for (int i = path.size() - 2; i >= 0; i--) {
            Location prev = path.get(i);
            if (prev != null && Objects.equals(prev.getWorld(), world)) {
                Vector diff = end.toVector().subtract(prev.toVector());
                diff.setY(0);
                if (diff.lengthSquared() > 1e-4) {
                    dir = diff.normalize();
                    break;
                }
            }
        }
        if (dir == null) {
            return path;
        }

        Block currentRail = RailUtil.findRailBlock(end);
        if (currentRail == null) {
            currentRail = RailUtil.findNearestRailBlock(end, 1);
        }
        if (currentRail == null) {
            return path;
        }

        List<Location> extended = new ArrayList<>(path);
        Set<String> visited = new HashSet<>();
        String startKey = RailUtil.blockKey(currentRail);
        if (startKey != null) visited.add(startKey);
        for (int i = path.size() - 2; i >= Math.max(0, path.size() - 12); i--) {
            Location prevLoc = path.get(i);
            Block prevRail = RailUtil.findRailBlock(prevLoc);
            if (prevRail != null) {
                String prevKey = RailUtil.blockKey(prevRail);
                if (prevKey != null) visited.add(prevKey);
            }
        }

        boolean enteredPlatform = matchesPlatform(targetStop, end, direction);
        int lastPlatformSize = enteredPlatform ? extended.size() : -1;
        double bufferWalked = 0.0;

        for (int step = 0; step < 64; step++) {
            Block nextRail = findNextPlatformRail(currentRail, dir, targetStop, direction, visited);
            if (nextRail == null) break;
            if (!world.isChunkLoaded(nextRail.getX() >> 4, nextRail.getZ() >> 4)) break;
            String nextKey = RailUtil.blockKey(nextRail);
            if (nextKey == null || !visited.add(nextKey)) break;

            Location curLoc = RailUtil.cartPositionOnRail(currentRail);
            Location nextLoc = RailUtil.cartPositionOnRail(nextRail);
            boolean onPlatform = matchesPlatform(targetStop, nextLoc, direction);
            if (!onPlatform) {
                if (enteredPlatform) {
                    if (trimToPlatformEnd || bufferWalked >= extraBufferBlocks) {
                        break;
                    }
                    bufferWalked += curLoc.distance(nextLoc);
                } else if (step >= 6) {
                    break;
                }
            } else {
                enteredPlatform = true;
                bufferWalked = 0.0;
            }

            Vector stepDir = nextLoc.toVector().subtract(curLoc.toVector());
            stepDir.setY(0);
            if (stepDir.lengthSquared() > 1e-4) {
                dir = stepDir.normalize();
            }
            extended.add(nextLoc);
            if (onPlatform) {
                lastPlatformSize = extended.size();
            }
            currentRail = nextRail;
        }

        if (trimToPlatformEnd) {
            if (lastPlatformSize < 0) {
                return path;
            }
            if (lastPlatformSize < extended.size()) {
                extended = new ArrayList<>(extended.subList(0, lastPlatformSize));
            }
            // 讓頭車停在最後一格金磚的前緣（+0.35 格內），為多節編組尾車預留最大進站空間
            Location tailEnd = extended.get(extended.size() - 1);
            if (tailEnd != null && dir != null && dir.lengthSquared() > 1e-4) {
                Location frontEdge = tailEnd.clone().add(dir.clone().multiply(0.35));
                if (matchesPlatform(targetStop, frontEdge, direction)) {
                    extended.add(frontEdge);
                }
            }
        }
        if (extended.size() == path.size()) {
            return path;
        }
        return densifyAndSnap(extended);
    }

    private static boolean matchesPlatform(Stop stop, Location loc, TravelDirection direction) {
        if (stop == null || loc == null) return false;
        return direction != null ? stop.containsPlatformRail(loc, direction) : stop.containsRail(loc);
    }

    /**
     * 在路徑上找出目標站點該方向月台金磚區段的正中間弧長距離。
     * 以首顆與尾顆進站金磚方塊中心投影至路徑上的弧長平均計算，確保單顆或奇/偶數顆金磚皆精準居中。
     */
    public static double findPlatformCenterDistance(List<Location> path, Stop targetStop, TravelDirection direction) {
        if (path == null || path.size() < 2 || targetStop == null) {
            return Double.NaN;
        }
        double acc = 0.0;
        double firstDist = Double.NaN;
        double lastDist = Double.NaN;
        Set<Long> seenGoldBlocks = new HashSet<>();

        for (int i = 0; i < path.size() - 1; i++) {
            Location a = path.get(i);
            Location b = path.get(i + 1);
            if (a == null || b == null || !Objects.equals(a.getWorld(), b.getWorld())) continue;
            double segLen = a.distance(b);
            if (segLen < 1e-6) continue;

            if (matchesPlatform(targetStop, a, direction)) {
                long packed = BlockCoords.pack(a.getBlockX(), a.getBlockY(), a.getBlockZ());
                if (seenGoldBlocks.add(packed)) {
                    double proj = acc + projectOnSegment(a, b, a.getBlockX() + 0.5, a.getBlockZ() + 0.5, segLen);
                    if (Double.isNaN(firstDist)) firstDist = proj;
                    lastDist = proj;
                }
            }
            if (i == path.size() - 2 && matchesPlatform(targetStop, b, direction)) {
                long packed = BlockCoords.pack(b.getBlockX(), b.getBlockY(), b.getBlockZ());
                if (seenGoldBlocks.add(packed)) {
                    double proj = acc + projectOnSegment(a, b, b.getBlockX() + 0.5, b.getBlockZ() + 0.5, segLen);
                    if (Double.isNaN(firstDist)) firstDist = proj;
                    lastDist = proj;
                }
            }
            acc += segLen;
        }

        if (Double.isNaN(firstDist) || Double.isNaN(lastDist)) {
            return Double.NaN;
        }
        return (firstDist + lastDist) * 0.5;
    }

    private static double projectOnSegment(Location a, Location b, double targetX, double targetZ, double segLen) {
        double dx = b.getX() - a.getX();
        double dz = b.getZ() - a.getZ();
        double horizSq = dx * dx + dz * dz;
        if (horizSq < 1e-8) return 0.0;
        double t = ((targetX - a.getX()) * dx + (targetZ - a.getZ()) * dz) / horizSq;
        t = Math.max(0.0, Math.min(1.0, t));
        return t * segLen;
    }

    /**
     * 沿目前軌道尋找下一格前進軌道（支援進站 90 度彎道與上下坡，並優先進入目標站點金磚月台）。
     */
    private static Block findNextPlatformRail(Block current, Vector dir, Stop targetStop,
                                              TravelDirection direction, Set<String> visited) {
        if (current == null || current.getWorld() == null) return null;
        World world = current.getWorld();
        Location curLoc = RailUtil.cartPositionOnRail(current);
        List<Vector> connectedDirs = RailUtil.getRailDirections(curLoc);
        boolean enforceConnected = connectedDirs != null && !connectedDirs.isEmpty();

        Block best = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    if (dx != 0 && dz != 0) continue;
                    if (dx == 0 && dz == 0) continue;
                    int nx = current.getX() + dx;
                    int nz = current.getZ() + dz;
                    if (!world.isChunkLoaded(nx >> 4, nz >> 4)) continue;
                    Block candidate = world.getBlockAt(nx, current.getY() + dy, nz);
                    if (!RailUtil.isRailMaterial(candidate.getType())) continue;

                    String key = RailUtil.blockKey(candidate);
                    if (key == null || visited.contains(key)) continue;

                    boolean matchesShape = false;
                    if (enforceConnected) {
                        for (Vector cDir : connectedDirs) {
                            if (Math.round(cDir.getX()) == dx && Math.round(cDir.getZ()) == dz) {
                                matchesShape = true;
                                break;
                            }
                        }
                        if (!matchesShape) continue;
                    }

                    Vector stepHoriz = new Vector(dx, 0, dz).normalize();
                    double dot = dir != null && dir.lengthSquared() > 1e-4 ? stepHoriz.dot(dir) : 0.0;
                    if (!enforceConnected && dot < -0.5) continue;

                    Location candLoc = RailUtil.cartPositionOnRail(candidate);
                    boolean onPlatform = matchesPlatform(targetStop, candLoc, direction);
                    double score = (onPlatform ? 1000.0 : 0.0) + (matchesShape ? 100.0 : 0.0) + dot;
                    if (score > bestScore) {
                        bestScore = score;
                        best = candidate;
                    }
                }
            }
        }
        return best;
    }

    /**
     * 若頭車實際停靠位置因居中或延伸停靠而位於目前站點金塊的更前方，則從實際頭車位置銜接路徑，避免發車第一 tick 往回瞬移。
     */
    public static List<Location> alignPathStart(List<Location> path, Location actualHeadLoc, Stop currentStop) {
        if (path == null || path.size() < 2 || actualHeadLoc == null || actualHeadLoc.getWorld() == null) {
            return path;
        }
        Location p0 = path.get(0);
        if (p0 == null || !Objects.equals(p0.getWorld(), actualHeadLoc.getWorld())) {
            return path;
        }
        if (p0.distanceSquared(actualHeadLoc) < 0.04) {
            return path;
        }

        int nearestIdx = 0;
        double bestDistSq = Double.MAX_VALUE;
        for (int i = 0; i < path.size() - 1; i++) {
            Location pt = path.get(i);
            if (pt == null || !Objects.equals(pt.getWorld(), actualHeadLoc.getWorld())) continue;
            double d = pt.distanceSquared(actualHeadLoc);
            if (d < bestDistSq) {
                bestDistSq = d;
                nearestIdx = i;
            }
        }
        if (bestDistSq > 9.0) {
            if (nearestIdx == 0 && bestDistSq <= 1024.0
                    && currentStop != null && matchesPlatform(currentStop, actualHeadLoc, null)) {
                Location p1 = path.get(1);
                if (p1 != null && Objects.equals(p1.getWorld(), actualHeadLoc.getWorld())) {
                    Vector seg = p1.toVector().subtract(p0.toVector());
                    Vector rel = actualHeadLoc.toVector().subtract(p0.toVector());
                    seg.setY(0);
                    rel.setY(0);
                    if (seg.dot(rel) <= 0.0) {
                        Location snappedHead = snapToRailHeight(actualHeadLoc);
                        List<Location> prepended = new ArrayList<>();
                        prepended.add(snappedHead != null ? snappedHead : actualHeadLoc.clone());
                        prepended.addAll(path);
                        return densifyAndSnap(prepended);
                    }
                }
            }
            return path;
        }
        if (nearestIdx == 0) {
            Location p1 = path.get(1);
            if (p1 == null || !Objects.equals(p1.getWorld(), actualHeadLoc.getWorld())) {
                return path;
            }
            Vector seg = p1.toVector().subtract(p0.toVector());
            Vector rel = actualHeadLoc.toVector().subtract(p0.toVector());
            seg.setY(0);
            rel.setY(0);
            if (seg.dot(rel) <= 0.0) {
                if (currentStop != null && matchesPlatform(currentStop, actualHeadLoc, null)) {
                    Location snappedHead = snapToRailHeight(actualHeadLoc);
                    List<Location> prepended = new ArrayList<>();
                    prepended.add(snappedHead != null ? snappedHead : actualHeadLoc.clone());
                    prepended.addAll(path);
                    return densifyAndSnap(prepended);
                }
                return path;
            }
        }

        List<Location> trimmed = new ArrayList<>();
        Location snappedStart = snapToRailHeight(actualHeadLoc);
        trimmed.add(snappedStart != null ? snappedStart : actualHeadLoc.clone());
        for (int i = nearestIdx + 1; i < path.size(); i++) {
            trimmed.add(path.get(i));
        }
        return trimmed.size() >= 2 ? trimmed : path;
    }

    private static Location snapToRail(Location loc) {
        if (loc == null) return null;
        // 避免在未加載區塊中同步尋找方塊，這會觸發區塊載入並可能導致主線程卡死（Watchdog 判定為 Infinite Loop）
        int chunkX = loc.getBlockX() >> 4;
        int chunkZ = loc.getBlockZ() >> 4;
        if (!loc.getWorld().isChunkLoaded(chunkX, chunkZ)) {
            return loc.clone();
        }
        Block rail = RailUtil.findNearestRailBlock(loc, 4);
        if (rail != null) return RailUtil.cartPositionOnRail(rail);
        return loc.clone();
    }

    /**
     * 僅吸附鐵軌高度與爬坡斜率，保留連續的浮點 X/Z 座標。
     * 避免將礦車強制吸附到方塊中心 (+0.5) 導致離站與進站低速時每格停滯瞬移。
     */
    public static Location snapToRailHeight(Location loc) {
        if (loc == null || loc.getWorld() == null) return null;
        int chunkX = loc.getBlockX() >> 4;
        int chunkZ = loc.getBlockZ() >> 4;
        if (!loc.getWorld().isChunkLoaded(chunkX, chunkZ)) {
            return loc.clone();
        }
        Block rail = RailUtil.findRailBlock(loc);
        if (rail == null) {
            rail = RailUtil.findNearestRailBlock(loc, 1);
        }
        if (rail != null) {
            double y = rail.getY();
            if (rail.getBlockData() instanceof org.bukkit.block.data.Rail r) {
                switch (r.getShape()) {
                    case ASCENDING_EAST -> y += Math.max(0.0, Math.min(1.0, loc.getX() - rail.getX()));
                    case ASCENDING_WEST -> y += Math.max(0.0, Math.min(1.0, rail.getX() + 1.0 - loc.getX()));
                    case ASCENDING_SOUTH -> y += Math.max(0.0, Math.min(1.0, loc.getZ() - rail.getZ()));
                    case ASCENDING_NORTH -> y += Math.max(0.0, Math.min(1.0, rail.getZ() + 1.0 - loc.getZ()));
                    default -> y += RailUtil.cartHeightOnRail(rail);
                }
            } else {
                y += RailUtil.cartHeightOnRail(rail);
            }
            Location out = loc.clone();
            out.setY(y);
            return out;
        }
        return loc.clone();
    }

    private static List<Location> segmentToLocations(List<RoutePoint> points, Location start, Location end) {
        List<Location> out = new ArrayList<>();
        out.add(snapToRail(start));
        for (RoutePoint p : points) {
            Location pt = p.toLocation();
            if (pt != null) out.add(snapToRail(pt));
        }
        out.add(snapToRail(end));
        return dedupe(out);
    }

    private static List<Location> sliceRoutePoints(List<RoutePoint> points, Location start, Location end) {
        if (points.isEmpty()) return List.of();
        int fromIdx = nearestIndex(points, start, 0);
        int toIdx = nearestIndex(points, end, fromIdx);
        if (fromIdx > toIdx) {
            int t = fromIdx;
            fromIdx = toIdx;
            toIdx = t;
        }
        List<Location> out = new ArrayList<>();
        out.add(snapToRail(start));
        for (int i = fromIdx; i <= toIdx; i++) {
            Location pt = points.get(i).toLocation();
            if (pt != null) out.add(snapToRail(pt));
        }
        out.add(snapToRail(end));
        return dedupe(out);
    }

    private static int nearestIndex(List<RoutePoint> points, Location loc, int minIndex) {
        int best = minIndex;
        double bestD = Double.MAX_VALUE;
        for (int i = minIndex; i < points.size(); i++) {
            RoutePoint p = points.get(i);
            if (!p.getWorld().equals(loc.getWorld().getName())) continue;
            double d = p.distanceSquared(loc);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    private static class Node implements Comparable<Node> {
        Block block;
        String key;
        double gCost;
        double fCost;

        Node(Block block, String key, double gCost, double fCost) {
            this.block = block;
            this.key = key;
            this.gCost = gCost;
            this.fCost = fCost;
        }

        @Override
        public int compareTo(Node o) {
            return Double.compare(this.fCost, o.fCost);
        }
    }

    private static List<Location> bfsAlongRails(Location start, Location end, int maxNodes) {
        Block startRail = RailUtil.findNearestRailBlock(start, 4);
        Block endRail = RailUtil.findNearestRailBlock(end, 4);
        if (startRail == null || endRail == null) return List.of();
        if (!startRail.getWorld().equals(endRail.getWorld())) return List.of();

        String goalKey = blockKey(endRail);
        Location endLoc = endRail.getLocation();

        Map<String, Block> parent = new HashMap<>();
        Map<String, Double> gCosts = new HashMap<>();
        java.util.PriorityQueue<Node> openSet = new java.util.PriorityQueue<>();
        Set<String> closedSet = new HashSet<>();

        String startKey = blockKey(startRail);
        gCosts.put(startKey, 0.0);
        openSet.add(new Node(startRail, startKey, 0.0, startRail.getLocation().distance(endLoc)));

        int expanded = 0;
        while (!openSet.isEmpty() && expanded++ < maxNodes) {
            Node cur = openSet.poll();
            
            if (cur.key.equals(goalKey)) {
                return blocksToLocations(reconstruct(parent, cur.block));
            }

            if (!closedSet.add(cur.key)) continue;

            for (Block nb : connectedRailNeighbors(cur.block)) {
                if (!nb.getWorld().isChunkLoaded(nb.getX() >> 4, nb.getZ() >> 4)) continue;
                String nk = blockKey(nb);
                if (closedSet.contains(nk)) continue;

                double tentativeG = cur.gCost + cur.block.getLocation().distance(nb.getLocation());
                double existingG = gCosts.getOrDefault(nk, Double.MAX_VALUE);

                if (tentativeG < existingG) {
                    parent.put(nk, cur.block);
                    gCosts.put(nk, tentativeG);
                    double fCost = tentativeG + nb.getLocation().distance(endLoc);
                    openSet.add(new Node(nb, nk, tentativeG, fCost));
                }
            }
        }
        return List.of();
    }

    /** 沿軌道拓撲朝目標貪婪行走（BFS 失敗時的備援） */
    private static List<Location> walkTowardTarget(Location start, Location end, int maxSteps) {
        Block cur = RailUtil.findNearestRailBlock(start, 4);
        Block goal = RailUtil.findNearestRailBlock(end, 4);
        if (cur == null || goal == null) return List.of();

        List<Location> path = new ArrayList<>();
        path.add(RailUtil.cartPositionOnRail(cur));
        Set<String> visited = new HashSet<>();
        visited.add(blockKey(cur));

        Vector toGoal = end.toVector().subtract(start.toVector());
        toGoal.setY(0);

        for (int i = 0; i < maxSteps; i++) {
            if (blockKey(cur).equals(blockKey(goal))) break;
            Vector stepDir = toGoal.clone();
            if (stepDir.lengthSquared() < 0.01) break;
            Block next = RailUtil.walkNextRail(cur, stepDir.normalize());
            if (next == null || !visited.add(blockKey(next))) break;
            cur = next;
            path.add(RailUtil.cartPositionOnRail(cur));
            toGoal = end.toVector().subtract(path.get(path.size() - 1).toVector());
            toGoal.setY(0);
        }
        if (!blockKey(cur).equals(blockKey(goal))) {
            path.add(RailUtil.cartPositionOnRail(goal));
        }
        return path;
    }

    private static List<Block> reconstruct(Map<String, Block> parent, Block end) {
        List<Block> chain = new ArrayList<>();
        Block cur = end;
        while (cur != null) {
            chain.add(0, cur);
            cur = parent.get(blockKey(cur));
        }
        return chain;
    }

    private static List<Location> blocksToLocations(List<Block> rails) {
        List<Location> out = new ArrayList<>();
        for (Block rail : rails) {
            Location pos = RailUtil.cartPositionOnRail(rail);
            if (pos != null) out.add(pos);
        }
        return out;
    }

    /** 僅取與當前軌道幾何相連的鄰格（轉彎/爬升），避免跳層 */
    private static List<Block> connectedRailNeighbors(Block rail) {
        List<Block> out = new ArrayList<>();
        if (rail == null) return out;
        Location center = RailUtil.cartPositionOnRail(rail);
        if (center == null) return out;

        for (Vector dir : RailUtil.getRailDirections(center)) {
            Block next = RailUtil.walkNextRail(rail, dir);
            if (next != null && !next.equals(rail)) out.add(next);
        }

        // 爬升/下降相鄰柱
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    if (Math.abs(dx) + Math.abs(dz) > 1) continue;
                    if (!rail.getWorld().isChunkLoaded((rail.getX() + dx) >> 4, (rail.getZ() + dz) >> 4)) continue;
                    Block rel = rail.getRelative(dx, dy, dz);
                    if (RailUtil.isRailMaterial(rel.getType()) && !rel.equals(rail)) {
                        out.add(rel);
                    }
                }
            }
        }
        return out;
    }

    /**
     * 路徑加密：每 {@value DENSIFY_STEP} 格插點，並吸附到最近鐵軌高度。
     */
    private static List<Location> densifyAndSnap(List<Location> sparse) {
        if (sparse.isEmpty()) return sparse;
        List<Location> dense = new ArrayList<>();
        Location first = snapToRailHeight(sparse.get(0));
        dense.add(first);

        for (int i = 0; i < sparse.size() - 1; i++) {
            Location a = sparse.get(i);
            Location b = sparse.get(i + 1);
            if (a == null || b == null) continue;

            double dist = a.distance(b);
            int steps = Math.max(1, (int) Math.ceil(dist / DENSIFY_STEP));
            // 限制最大步數，避免極遠距離（例如跨越數千格的直線飛行）產生過多節點導致記憶體與運算過載
            if (steps > 1000) steps = 1000;
            
            for (int s = 1; s <= steps; s++) {
                double t = s / (double) steps;
                Location mid = new Location(a.getWorld(),
                        a.getX() + (b.getX() - a.getX()) * t,
                        a.getY() + (b.getY() - a.getY()) * t,
                        a.getZ() + (b.getZ() - a.getZ()) * t);
                dense.add(snapToRailHeight(mid));
            }
        }
        return dedupe(dense);
    }

    private static List<Location> dedupe(List<Location> in) {
        List<Location> out = new ArrayList<>();
        Location last = null;
        for (Location loc : in) {
            if (loc == null) continue;
            if (last != null && last.distanceSquared(loc) < 0.02) continue;
            out.add(loc);
            last = loc;
        }
        return out;
    }

    private static String blockKey(Block b) {
        return b.getWorld().getName() + "@" + b.getX() + "," + b.getY() + "," + b.getZ();
    }

    /** 依路徑弧長比例取樣（0~1），輸出必吸附鐵軌高度，維持平滑連續的 X/Z 座標 */
    public static Location sampleAt(List<Location> path, double t) {
        if (path == null || path.isEmpty()) return null;
        if (path.size() == 1 || t <= 0) return snapToRailHeight(path.get(0).clone());
        if (t >= 1) return snapToRailHeight(path.get(path.size() - 1).clone());

        double total = 0;
        double[] segLen = new double[path.size() - 1];
        for (int i = 0; i < path.size() - 1; i++) {
            Location a = path.get(i);
            Location b = path.get(i + 1);
            if (a == null || b == null || a.getWorld() == null || !a.getWorld().equals(b.getWorld())) {
                segLen[i] = 0;
            } else {
                segLen[i] = a.distance(b);
            }
            total += segLen[i];
        }
        if (total < 0.001) return snapToRailHeight(path.get(path.size() - 1).clone());

        double want = t * total;
        double acc = 0;
        for (int i = 0; i < segLen.length; i++) {
            if (acc + segLen[i] >= want) {
                double local = segLen[i] < 0.001 ? 0 : (want - acc) / segLen[i];
                Location a = path.get(i);
                Location b = path.get(i + 1);
                Location out = new Location(a.getWorld(),
                        a.getX() + (b.getX() - a.getX()) * local,
                        a.getY() + (b.getY() - a.getY()) * local,
                        a.getZ() + (b.getZ() - a.getZ()) * local);
                Vector dir = b.toVector().subtract(a.toVector());
                Location snapped = snapToRailHeight(out);
                if (dir.lengthSquared() > 0.0001) {
                    snapped.setDirection(dir);
                }
                return snapped;
            }
            acc += segLen[i];
        }
        return snapToRailHeight(path.get(path.size() - 1).clone());
    }

    /**
     * 計算路徑的累計 3D 弧長（無效或少於 2 個點時回傳 0.0）。
     */
    public static double totalLength(List<Location> path) {
        if (path == null || path.size() < 2) return 0.0;
        double total = 0.0;
        for (int i = 0; i < path.size() - 1; i++) {
            Location a = path.get(i);
            Location b = path.get(i + 1);
            if (a == null || b == null || !Objects.equals(a.getWorld(), b.getWorld())) {
                continue;
            }
            total += a.distance(b);
        }
        return total;
    }

    /**
     * 依指定弧長（方塊距離）沿路徑取樣座標：
     * - distance <= 0：自起點沿起點至第二點的水平反方向外推 |distance| 格並維持起點 Y。
     * - distance >= totalLength：回傳終點複本。
     * - 其餘區間依弧長比例線性內插，並於支援世界資訊時執行 {@link #snapToRailHeight(Location)}。
     */
    public static Location sampleAtDistance(List<Location> path, double distance) {
        if (path == null || path.isEmpty()) return null;
        if (path.size() == 1) {
            Location only = path.get(0);
            return only == null ? null : only.clone();
        }

        if (distance <= 0.0) {
            Location p0 = path.get(0);
            if (p0 == null) return null;
            Location p1 = path.get(1);
            Location out = p0.clone();
            if (p1 != null && Objects.equals(p0.getWorld(), p1.getWorld())) {
                double dx = p1.getX() - p0.getX();
                double dz = p1.getZ() - p0.getZ();
                double horizLen = Math.hypot(dx, dz);
                if (horizLen > 1e-6) {
                    double ux = dx / horizLen;
                    double uz = dz / horizLen;
                    double back = Math.abs(distance);
                    out.setX(p0.getX() - ux * back);
                    out.setZ(p0.getZ() - uz * back);
                    out.setY(p0.getY());
                    out.setDirection(new Vector(ux, 0.0, uz));
                }
            }
            return out;
        }

        double[] segLen = new double[path.size() - 1];
        double total = 0.0;
        for (int i = 0; i < path.size() - 1; i++) {
            Location a = path.get(i);
            Location b = path.get(i + 1);
            if (a != null && b != null && Objects.equals(a.getWorld(), b.getWorld())) {
                segLen[i] = a.distance(b);
            }
            total += segLen[i];
        }

        Location last = path.get(path.size() - 1);
        if (distance >= total || total < 0.001) {
            return last == null ? null : last.clone();
        }

        double acc = 0.0;
        for (int i = 0; i < segLen.length; i++) {
            if (acc + segLen[i] >= distance) {
                Location a = path.get(i);
                Location b = path.get(i + 1);
                if (a == null || b == null) continue;
                double local = segLen[i] < 0.001 ? 0.0 : (distance - acc) / segLen[i];
                Location out = new Location(a.getWorld(),
                        a.getX() + (b.getX() - a.getX()) * local,
                        a.getY() + (b.getY() - a.getY()) * local,
                        a.getZ() + (b.getZ() - a.getZ()) * local);
                Location snapped = out.getWorld() != null ? snapToRailHeight(out) : out;
                if (snapped == null) snapped = out;
                Vector dir = b.toVector().subtract(a.toVector());
                if (dir.lengthSquared() > 0.0001) {
                    snapped.setDirection(dir);
                }
                return snapped;
            }
            acc += segLen[i];
        }
        return last == null ? null : last.clone();
    }

    public static double easeInOut(double t) {
        return t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
    }

    /**
     * 平滑 S 型梯形巡航過渡曲線 (Smooth S-Curve Cruise Profile)：
     * 1. 離站起步 (前 20%): 二次平滑加速至巡航速度，結合極小線性基底避免初始停滯。
     * 2. 中間巡航 (中段 60%): 維持高於平均速度之恆定高速巡航 (1.24x)，重現列車高速穿梭之「速度感」。
     * 3. 靠站減速 (後 20%): 平滑平緩減速至零，精準無頓挫停靠月台金磚。
     */
    public static double smoothTransit(double t) {
        double clamped = Math.max(0.0, Math.min(1.0, t));
        double a = 0.20; // 起步加速區間比例
        double d = 0.20; // 靠站減速區間比例
        double vc = 1.0 / (1.0 - (a + d) / 2.0); // 巡航速度係數 = 1.25

        double trap;
        if (clamped < a) {
            trap = (vc / (2.0 * a)) * clamped * clamped;
        } else if (clamped <= 1.0 - d) {
            trap = (vc * a / 2.0) + vc * (clamped - a);
        } else {
            double u = 1.0 - clamped;
            trap = 1.0 - (vc / (2.0 * d)) * u * u;
        }

        // 注入 5% 線性基底保證起步首 tick 即具備細微位移，95% 梯形高速巡航
        return 0.05 * clamped + 0.95 * trap;
    }
}
