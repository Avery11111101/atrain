package com.avery.atrain.manager;

import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class ChatInputManager {

    public enum Type {
        STOP_NAME,
        STOP_ENGLISH_NAME,
        STOP_INFO_PREV,
        STOP_INFO_NEXT,
        STOP_KEY_STATION,
        STOP_KEY_DIRECTION,
        STOP_ADMIN_INFO,
        STOP_FARE_AMOUNT,
        LINE_CREATE,
        LINE_RENAME,
        LINE_COLOR,
        LINE_FARE_AMOUNT,
        SPEED_BLOCK_SPEED
    }

    private static final long TIMEOUT_MS = 60_000L;

    public record Pending(Type type, String contextId, long expiresAt) {}

    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();

    public void setPending(Player player, Type type, String contextId) {
        pending.put(player.getUniqueId(), new Pending(type, contextId, System.currentTimeMillis() + TIMEOUT_MS));
    }

    public Pending getPending(Player player) {
        Pending p = pending.get(player.getUniqueId());
        if (p == null) return null;
        if (System.currentTimeMillis() > p.expiresAt()) {
            pending.remove(player.getUniqueId());
            return null;
        }
        return p;
    }

    public void clear(Player player) {
        pending.remove(player.getUniqueId());
    }

    public void clearAll() {
        pending.clear();
    }

    public boolean hasPending(Player player) {
        return getPending(player) != null;
    }
}
