package com.avery.atrain.manager;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.listener.ChatInputListener;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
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
    private static final long TIMEOUT_TICKS = 20L * 60L;

    public record Pending(Type type, String contextId, long expiresAt) {}

    public static final class Session {
        private final Pending pending;
        private volatile ChatInputListener listener;
        private volatile BukkitTask timeoutTask;
        private volatile boolean closed;

        private Session(Pending pending) {
            this.pending = pending;
        }

        public Pending pending() {
            return pending;
        }

        public boolean isExpired() {
            return System.currentTimeMillis() > pending.expiresAt();
        }

        public boolean isClosed() {
            return closed;
        }

        private void markClosed() {
            this.closed = true;
        }

        private ChatInputListener getListener() {
            return listener;
        }

        private void setListener(ChatInputListener listener) {
            this.listener = listener;
        }

        private void setTimeoutTask(BukkitTask timeoutTask) {
            this.timeoutTask = timeoutTask;
        }

        private BukkitTask getTimeoutTask() {
            return timeoutTask;
        }
    }

    private final AtrainPlugin plugin;
    private final Map<UUID, Session> pending = new ConcurrentHashMap<>();

    public ChatInputManager(AtrainPlugin plugin) {
        this.plugin = plugin;
    }

    public void setPending(Player player, Type type, String contextId) {
        clear(player);
        UUID playerId = player.getUniqueId();
        Session session = new Session(new Pending(type, contextId, System.currentTimeMillis() + TIMEOUT_MS));
        pending.put(playerId, session);
        registerSessionListener(playerId, session);
        BukkitTask timeoutTask = Bukkit.getScheduler().runTaskLater(
                plugin,
                () -> clearIfMatch(playerId, session),
                TIMEOUT_TICKS
        );
        session.setTimeoutTask(timeoutTask);
    }

    public Pending getPending(Player player) {
        UUID playerId = player.getUniqueId();
        Session session = pending.get(playerId);
        if (session == null || session.isClosed()) {
            return null;
        }
        if (session.isExpired()) {
            clearIfMatch(playerId, session);
            return null;
        }
        return session.pending();
    }

    public void clear(Player player) {
        Session removed = pending.remove(player.getUniqueId());
        if (removed != null) {
            closeSession(removed);
        }
    }

    public void clearIfMatch(UUID playerId, Session session) {
        if (pending.remove(playerId, session) || !session.isClosed()) {
            closeSession(session);
        }
    }

    public void clearAll() {
        List<Session> snapshot = new ArrayList<>(pending.values());
        pending.clear();
        for (Session session : snapshot) {
            closeSession(session);
        }
    }

    public boolean hasPending(Player player) {
        return getPending(player) != null;
    }

    public void onListenerExecuted(UUID playerId, Session session, ChatInputListener executedListener, String message) {
        if (session.isClosed() || pending.get(playerId) != session || session.getListener() != executedListener) {
            return;
        }
        Player player = Bukkit.getPlayer(playerId);
        if (player == null || !player.isOnline()) {
            clearIfMatch(playerId, session);
            return;
        }

        executedListener.handleInput(player, session.pending(), message);

        // 若驗證未通過而保留 pending 狀態，重新註冊下一輪動態監聽器讓玩家重試
        if (pending.get(playerId) == session && !session.isClosed()) {
            if (session.isExpired()) {
                clearIfMatch(playerId, session);
            } else {
                registerSessionListener(playerId, session);
            }
        }
    }

    private void registerSessionListener(UUID playerId, Session session) {
        ChatInputListener listener = new ChatInputListener(plugin, playerId, session);
        session.setListener(listener);
        Bukkit.getPluginManager().registerEvents(listener, plugin);
    }

    private void closeSession(Session session) {
        session.markClosed();
        BukkitTask timeoutTask = session.getTimeoutTask();
        if (timeoutTask != null) {
            timeoutTask.cancel();
        }
        ChatInputListener listener = session.getListener();
        if (listener != null) {
            if (Bukkit.isPrimaryThread() || !plugin.isEnabled()) {
                HandlerList.unregisterAll(listener);
            } else {
                Bukkit.getScheduler().runTask(plugin, () -> HandlerList.unregisterAll(listener));
            }
        }
    }
}
