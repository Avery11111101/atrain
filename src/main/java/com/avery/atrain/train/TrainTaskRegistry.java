package com.avery.atrain.train;

import org.bukkit.entity.Minecart;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class TrainTaskRegistry {
    private static final Map<UUID, TrainMovementTask> tasks = new ConcurrentHashMap<>();

    public static void register(Minecart cart, TrainMovementTask task) {
        if (cart == null) return;
        TrainMovementTask old = tasks.put(cart.getUniqueId(), task);
        if (old != null && old != task) old.cancel();
    }

    public static void unregister(Minecart cart) {
        if (cart != null) tasks.remove(cart.getUniqueId());
    }

    public static TrainMovementTask get(Minecart cart) {
        return cart == null ? null : tasks.get(cart.getUniqueId());
    }

    public static void cancel(Minecart cart) {
        if (cart == null) return;
        TrainMovementTask task = tasks.remove(cart.getUniqueId());
        if (task != null) task.cancel();
    }

    public static void cancelAllTasks() {
        for (TrainMovementTask task : new java.util.ArrayList<>(tasks.values())) {
            task.cancel();
        }
        tasks.clear();
    }

    public static void shutdownAllTasks() {
        for (TrainMovementTask task : new java.util.ArrayList<>(tasks.values())) {
            task.forceEnd();
        }
        tasks.clear();
    }
}
