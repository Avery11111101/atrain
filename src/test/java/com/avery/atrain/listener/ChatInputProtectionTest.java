package com.avery.atrain.listener;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.gui.GuiManager;
import com.avery.atrain.i18n.LanguageManager;
import com.avery.atrain.manager.ChatInputManager;
import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.chat.SignedMessage;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredListener;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

@SuppressWarnings("deprecation")
class ChatInputProtectionTest {

    private Server previousServer;
    private final List<Runnable> nextTickTasks = new ArrayList<>();
    private final List<Runnable> delayedTasks = new ArrayList<>();
    private final List<Long> delayedTicks = new ArrayList<>();
    private final List<Listener> registeredListeners = new ArrayList<>();
    private final List<Runnable> cancelledChecks = new ArrayList<>();
    private final AtomicInteger openLineListCalls = new AtomicInteger();
    private boolean primaryThread = true;

    private AtrainPlugin plugin;
    private ChatInputManager chatInputManager;
    private UUID targetId;
    private Player targetPlayer;
    private Player otherPlayer;

    @BeforeEach
    void setUp() throws Exception {
        previousServer = getBukkitServerField();
        nextTickTasks.clear();
        delayedTasks.clear();
        delayedTicks.clear();
        registeredListeners.clear();
        cancelledChecks.clear();
        openLineListCalls.set(0);
        primaryThread = true;

        targetId = UUID.randomUUID();
        targetPlayer = stubPlayer(targetId, "Target");
        otherPlayer = stubPlayer(UUID.randomUUID(), "Other");

        BukkitScheduler scheduler = (BukkitScheduler) Proxy.newProxyInstance(
                BukkitScheduler.class.getClassLoader(),
                new Class<?>[]{BukkitScheduler.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "runTask" -> {
                        Runnable r = (Runnable) args[1];
                        nextTickTasks.add(r);
                        yield stubTask(cancelledChecks);
                    }
                    case "runTaskLater" -> {
                        Runnable r = (Runnable) args[1];
                        long delay = (Long) args[2];
                        delayedTasks.add(r);
                        delayedTicks.add(delay);
                        yield stubTask(cancelledChecks);
                    }
                    default -> null;
                }
        );

        PluginManager pluginManager = (PluginManager) Proxy.newProxyInstance(
                PluginManager.class.getClassLoader(),
                new Class<?>[]{PluginManager.class},
                (proxy, method, args) -> {
                    if ("registerEvents".equals(method.getName())) {
                        Listener listener = (Listener) args[0];
                        Plugin owner = (Plugin) args[1];
                        registeredListeners.add(listener);
                        registerIntoHandlerLists(listener, owner);
                        return null;
                    }
                    return null;
                }
        );

        Server server = (Server) Proxy.newProxyInstance(
                Server.class.getClassLoader(),
                new Class<?>[]{Server.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getScheduler" -> scheduler;
                    case "getPluginManager" -> pluginManager;
                    case "isPrimaryThread" -> primaryThread;
                    case "getPlayer" -> {
                        if (args != null && args.length == 1 && targetId.equals(args[0])) {
                            yield targetPlayer;
                        }
                        yield null;
                    }
                    case "getLogger" -> Logger.getLogger("ChatInputProtectionTest");
                    default -> null;
                }
        );
        setBukkitServerField(server);

        plugin = allocate(AtrainPlugin.class);
        setField(JavaPlugin.class, plugin, "isEnabled", true);
        chatInputManager = new ChatInputManager(plugin);
        setField(AtrainPlugin.class, plugin, "chatInputManager", chatInputManager);

        LanguageManager stubLang = stubLanguageManager();
        GuiManager stubGui = new GuiManager(null) {
            @Override
            public void openLineList(Player player, int page) {
                openLineListCalls.incrementAndGet();
            }
        };
        setField(AtrainPlugin.class, plugin, "languageManager", stubLang);
        setField(AtrainPlugin.class, plugin, "guiManager", stubGui);
    }

    @AfterEach
    void tearDown() throws Exception {
        for (Listener listener : registeredListeners) {
            HandlerList.unregisterAll(listener);
        }
        setBukkitServerField(previousServer);
    }

    @Test
    @DisplayName("應同時於 LOWEST 與 HIGHEST 攔截雙事件、清空接收者、去重執行回呼並延遲註銷")
    void testDualEventLowestAndHighestProtectionWithDeferredUnregister() {
        chatInputManager.setPending(targetPlayer, ChatInputManager.Type.LINE_CREATE, null);

        assertEquals(1, registeredListeners.size());
        Listener sessionListener = registeredListeners.get(0);
        assertTrue(isRegistered(AsyncChatEvent.getHandlerList(), sessionListener));
        assertTrue(isRegistered(AsyncPlayerChatEvent.getHandlerList(), sessionListener));

        Set<Audience> viewers = new HashSet<>(Set.of(targetPlayer, otherPlayer));
        AsyncChatEvent paperEvent = new AsyncChatEvent(
                true,
                targetPlayer,
                viewers,
                ChatRenderer.defaultRenderer(),
                Component.text("cancel"),
                Component.text("cancel"),
                allocateSafeSignedMessage()
        );
        Set<Player> recipients = new HashSet<>(Set.of(targetPlayer, otherPlayer));
        @SuppressWarnings("deprecation")
        AsyncPlayerChatEvent legacyEvent = new AsyncPlayerChatEvent(true, targetPlayer, "cancel", recipients);

        // 模擬非同步聊天執行緒
        primaryThread = false;

        // 1. 先執行 LOWEST
        dispatchPriority(AsyncChatEvent.getHandlerList(), paperEvent, EventPriority.LOWEST);
        assertTrue(paperEvent.isCancelled(), "AsyncChatEvent LOWEST 必須取消事件");
        assertTrue(paperEvent.viewers().isEmpty(), "AsyncChatEvent LOWEST 必須清空 viewers");

        dispatchPriority(AsyncPlayerChatEvent.getHandlerList(), legacyEvent, EventPriority.LOWEST);
        assertTrue(legacyEvent.isCancelled(), "AsyncPlayerChatEvent LOWEST 必須取消事件");
        assertTrue(legacyEvent.getRecipients().isEmpty(), "AsyncPlayerChatEvent LOWEST 必須清空 recipients");

        // 2. 驗證不可在事件觸發當下立刻註銷，必須延遲到下一個 tick
        assertTrue(isRegistered(AsyncChatEvent.getHandlerList(), sessionListener),
                "事件觸發當下不可立刻註銷 AsyncChatEvent 監聽器");
        assertTrue(isRegistered(AsyncPlayerChatEvent.getHandlerList(), sessionListener),
                "事件觸發當下不可立刻註銷 AsyncPlayerChatEvent 監聽器");
        assertEquals(1, nextTickTasks.size(), "AtomicBoolean 應確保雙事件僅排程一次主執行緒回呼");

        // 3. 模擬第三方插件在 NORMAL 嘗試解除取消並重新塞入接收者，驗證 HIGHEST 再次強制攔截
        paperEvent.setCancelled(false);
        paperEvent.viewers().add(otherPlayer);
        legacyEvent.setCancelled(false);
        legacyEvent.getRecipients().add(otherPlayer);

        dispatchPriority(AsyncChatEvent.getHandlerList(), paperEvent, EventPriority.HIGHEST);
        assertTrue(paperEvent.isCancelled(), "AsyncChatEvent HIGHEST 必須再次強制取消事件");
        assertTrue(paperEvent.viewers().isEmpty(), "AsyncChatEvent HIGHEST 必須再次清空 viewers");

        dispatchPriority(AsyncPlayerChatEvent.getHandlerList(), legacyEvent, EventPriority.HIGHEST);
        assertTrue(legacyEvent.isCancelled(), "AsyncPlayerChatEvent HIGHEST 必須再次強制取消事件");
        assertTrue(legacyEvent.getRecipients().isEmpty(), "AsyncPlayerChatEvent HIGHEST 必須再次清空 recipients");

        // 4. 切換回主執行緒執行下一個 tick 的延遲註銷與回呼
        primaryThread = true;
        nextTickTasks.get(0).run();
        assertEquals(1, openLineListCalls.get(), "cancel 回呼應精確執行一次");
        assertFalse(isRegistered(AsyncChatEvent.getHandlerList(), sessionListener),
                "延遲任務執行後必須已註銷 AsyncChatEvent 監聽器");
        assertFalse(isRegistered(AsyncPlayerChatEvent.getHandlerList(), sessionListener),
                "延遲任務執行後必須已註銷 AsyncPlayerChatEvent 監聽器");
        assertFalse(chatInputManager.hasPending(targetPlayer), "完成取消後應清除 pending 狀態");
    }

    @Test
    @DisplayName("非目標玩家發言不應被攔截，且超時任務應自動清理並註銷監聽器")
    void testNonTargetIgnoredAndTimeoutAutoCleanup() {
        chatInputManager.setPending(targetPlayer, ChatInputManager.Type.LINE_CREATE, null);
        Listener sessionListener = registeredListeners.get(0);

        Set<Audience> viewers = new HashSet<>(Set.of(otherPlayer));
        AsyncChatEvent otherPaperEvent = new AsyncChatEvent(
                true,
                otherPlayer,
                viewers,
                ChatRenderer.defaultRenderer(),
                Component.text("hello"),
                Component.text("hello"),
                allocateSafeSignedMessage()
        );
        Set<Player> recipients = new HashSet<>(Set.of(otherPlayer));
        @SuppressWarnings("deprecation")
        AsyncPlayerChatEvent otherLegacyEvent = new AsyncPlayerChatEvent(true, otherPlayer, "hello", recipients);

        dispatchPriority(AsyncChatEvent.getHandlerList(), otherPaperEvent, EventPriority.LOWEST);
        dispatchPriority(AsyncChatEvent.getHandlerList(), otherPaperEvent, EventPriority.HIGHEST);
        dispatchPriority(AsyncPlayerChatEvent.getHandlerList(), otherLegacyEvent, EventPriority.LOWEST);
        dispatchPriority(AsyncPlayerChatEvent.getHandlerList(), otherLegacyEvent, EventPriority.HIGHEST);

        assertFalse(otherPaperEvent.isCancelled());
        assertEquals(1, otherPaperEvent.viewers().size());
        assertFalse(otherLegacyEvent.isCancelled());
        assertEquals(1, otherLegacyEvent.getRecipients().size());
        assertTrue(nextTickTasks.isEmpty());

        assertEquals(1, delayedTasks.size());
        assertEquals(1200L, delayedTicks.get(0));
        delayedTasks.get(0).run();

        assertFalse(chatInputManager.hasPending(targetPlayer), "超時後應自動清理 pending");
        assertFalse(isRegistered(AsyncChatEvent.getHandlerList(), sessionListener),
                "超時後應自動註銷監聽器");
    }

    @Test
    @DisplayName("驗證失敗保留 pending 狀態時應於下個 tick 註銷舊監聽器並重新註冊新監聽器供重試")
    void testRetryReRegistersListenerOnValidationFailure() {
        chatInputManager.setPending(targetPlayer, ChatInputManager.Type.LINE_CREATE, null);
        Listener firstListener = registeredListeners.get(0);

        AsyncChatEvent blankEvent = new AsyncChatEvent(
                true,
                targetPlayer,
                new HashSet<>(Set.of(otherPlayer)),
                ChatRenderer.defaultRenderer(),
                Component.text("   "),
                Component.text("   "),
                allocateSafeSignedMessage()
        );

        dispatchPriority(AsyncChatEvent.getHandlerList(), blankEvent, EventPriority.LOWEST);
        dispatchPriority(AsyncChatEvent.getHandlerList(), blankEvent, EventPriority.HIGHEST);
        assertEquals(1, nextTickTasks.size());

        nextTickTasks.get(0).run();

        assertFalse(isRegistered(AsyncChatEvent.getHandlerList(), firstListener),
                "舊監聽器應已被註銷");
        assertTrue(chatInputManager.hasPending(targetPlayer),
                "空白輸入驗證失敗應保留 pending 讓玩家重試");
        assertEquals(2, registeredListeners.size(),
                "應為重試建立並註冊新的動態監聽器");
        Listener secondListener = registeredListeners.get(1);
        assertNotSame(firstListener, secondListener);
        assertTrue(isRegistered(AsyncChatEvent.getHandlerList(), secondListener));
    }

    private static void registerIntoHandlerLists(Listener listener, Plugin owner) {
        for (Method m : listener.getClass().getDeclaredMethods()) {
            EventHandler eh = m.getAnnotation(EventHandler.class);
            if (eh == null || m.getParameterCount() != 1) continue;
            Class<?> eventType = m.getParameterTypes()[0];
            HandlerList list = eventType == AsyncChatEvent.class
                    ? AsyncChatEvent.getHandlerList()
                    : AsyncPlayerChatEvent.getHandlerList();
            m.setAccessible(true);
            list.register(new RegisteredListener(
                    listener,
                    (l, event) -> {
                        if (eventType.isInstance(event)) {
                            try {
                                m.invoke(l, event);
                            } catch (Exception e) {
                                throw new RuntimeException(e);
                            }
                        }
                    },
                    eh.priority(),
                    owner,
                    eh.ignoreCancelled()
            ));
        }
    }

    private static void dispatchPriority(HandlerList list, org.bukkit.event.Event event, EventPriority priority) {
        for (RegisteredListener rl : list.getRegisteredListeners()) {
            if (rl.getPriority() != priority) continue;
            try {
                rl.callEvent(event);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }

    private static boolean isRegistered(HandlerList list, Listener listener) {
        for (RegisteredListener rl : list.getRegisteredListeners()) {
            if (rl.getListener() == listener) return true;
        }
        return false;
    }

    private static BukkitTask stubTask(List<Runnable> cancelledChecks) {
        AtomicInteger dummy = new AtomicInteger();
        return (BukkitTask) Proxy.newProxyInstance(
                BukkitTask.class.getClassLoader(),
                new Class<?>[]{BukkitTask.class},
                (proxy, method, args) -> {
                    if ("cancel".equals(method.getName())) {
                        cancelledChecks.add(dummy::incrementAndGet);
                    }
                    return null;
                }
        );
    }

    private static Player stubPlayer(UUID id, String name) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getName" -> name;
                    case "isOnline" -> true;
                    case "hasPermission" -> true;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> id.hashCode();
                    default -> null;
                }
        );
    }

    private static LanguageManager stubLanguageManager() throws Exception {
        // 使用簡短 subclass 覆寫 get，避免動態載入 YAML 檔案
        return new LanguageManager(null) {
            @Override
            public String get(Player player, String key) {
                return key;
            }
        };
    }

    private static SignedMessage allocateSafeSignedMessage() {
        return (SignedMessage) Proxy.newProxyInstance(
                SignedMessage.class.getClassLoader(),
                new Class<?>[]{SignedMessage.class},
                (proxy, method, args) -> null
        );
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> clazz) throws Exception {
        Field f = Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        Unsafe unsafe = (Unsafe) f.get(null);
        return (T) unsafe.allocateInstance(clazz);
    }

    private static void setField(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static Server getBukkitServerField() throws Exception {
        Field f = Bukkit.class.getDeclaredField("server");
        f.setAccessible(true);
        return (Server) f.get(null);
    }

    private static void setBukkitServerField(Server server) throws Exception {
        Field f = Bukkit.class.getDeclaredField("server");
        f.setAccessible(true);
        f.set(null, server);
    }
}
