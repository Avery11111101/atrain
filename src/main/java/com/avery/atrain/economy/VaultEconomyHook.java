package com.avery.atrain.economy;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicesManager;

import java.util.Locale;

/**
 * Vault 經濟系統掛鉤實作。
 * 透過 Bukkit ServicesManager 解析 {@link net.milkbowl.vault.economy.Economy}，
 * 在未安裝 Vault 或沒有經濟提供者時可安全初始化並優雅降級。
 */
public class VaultEconomyHook implements EconomyHook {

    private final Server server;
    private volatile EconomyHook delegate;

    public VaultEconomyHook() {
        this(Bukkit.getServer());
    }

    public VaultEconomyHook(Plugin plugin) {
        this(plugin != null ? plugin.getServer() : Bukkit.getServer());
    }

    VaultEconomyHook(Server server) {
        this.server = server;
        refresh();
    }

    /**
     * 重新向 Bukkit ServicesManager 查詢 Vault 經濟服務。
     *
     * @return 是否成功連接可用的 Vault 經濟提供者
     */
    public final boolean refresh() {
        if (server == null) {
            delegate = null;
            return false;
        }
        try {
            Class.forName("net.milkbowl.vault.economy.Economy");
            ServicesManager servicesManager = server.getServicesManager();
            if (servicesManager == null) {
                delegate = null;
                return false;
            }
            EconomyHook resolved = VaultBridge.resolve(servicesManager);
            delegate = resolved;
            return resolved != null && resolved.isAvailable();
        } catch (Throwable t) {
            delegate = null;
            return false;
        }
    }

    @Override
    public boolean isAvailable() {
        EconomyHook current = delegate;
        return current != null && current.isAvailable();
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        EconomyHook current = delegate;
        if (current == null || player == null) {
            return 0.0;
        }
        return current.getBalance(player);
    }

    @Override
    public boolean has(OfflinePlayer player, double amount) {
        if (amount <= 0.0) {
            return Double.isFinite(amount) && amount == 0.0;
        }
        EconomyHook current = delegate;
        if (current == null || player == null || !Double.isFinite(amount)) {
            return false;
        }
        return current.has(player, amount);
    }

    @Override
    public boolean withdraw(OfflinePlayer player, double amount) {
        if (!Double.isFinite(amount) || amount < 0.0) {
            return false;
        }
        if (amount == 0.0) {
            return true;
        }
        EconomyHook current = delegate;
        if (current == null || player == null) {
            return false;
        }
        return current.withdraw(player, amount);
    }

    @Override
    public boolean deposit(OfflinePlayer player, double amount) {
        if (!Double.isFinite(amount) || amount < 0.0) {
            return false;
        }
        if (amount == 0.0) {
            return true;
        }
        EconomyHook current = delegate;
        if (current == null || player == null) {
            return false;
        }
        return current.deposit(player, amount);
    }

    @Override
    public String format(double amount) {
        double safeAmount = Double.isFinite(amount) ? Math.max(0.0, amount) : 0.0;
        EconomyHook current = delegate;
        if (current != null) {
            String formatted = current.format(safeAmount);
            if (formatted != null && !formatted.isBlank()) {
                return formatted;
            }
        }
        return String.format(Locale.ROOT, "%.2f", safeAmount);
    }

    /**
     * 隔離直接參考 Vault {@link Economy} 類別的橋接器，
     * 確保未安裝 Vault 時不會在載入 {@link VaultEconomyHook} 當下觸發 NoClassDefFoundError。
     */
    private static final class VaultBridge {
        private static EconomyHook resolve(ServicesManager servicesManager) {
            RegisteredServiceProvider<Economy> registration =
                    servicesManager.getRegistration(net.milkbowl.vault.economy.Economy.class);
            if (registration == null) {
                return null;
            }
            Economy provider = registration.getProvider();
            return provider != null ? new VaultDelegate(provider) : null;
        }
    }

    private static final class VaultDelegate implements EconomyHook {
        private final Economy economy;

        private VaultDelegate(Economy economy) {
            this.economy = economy;
        }

        @Override
        public boolean isAvailable() {
            return economy != null && economy.isEnabled();
        }

        @Override
        public double getBalance(OfflinePlayer player) {
            if (!isAvailable() || player == null) {
                return 0.0;
            }
            return economy.getBalance(player);
        }

        @Override
        public boolean has(OfflinePlayer player, double amount) {
            if (!isAvailable() || player == null) {
                return false;
            }
            return economy.has(player, amount);
        }

        @Override
        public boolean withdraw(OfflinePlayer player, double amount) {
            if (!isAvailable() || player == null) {
                return false;
            }
            EconomyResponse response = economy.withdrawPlayer(player, amount);
            return response != null && response.transactionSuccess();
        }

        @Override
        public boolean deposit(OfflinePlayer player, double amount) {
            if (!isAvailable() || player == null) {
                return false;
            }
            EconomyResponse response = economy.depositPlayer(player, amount);
            return response != null && response.transactionSuccess();
        }

        @Override
        public String format(double amount) {
            if (!isAvailable()) {
                return String.format(Locale.ROOT, "%.2f", amount);
            }
            return economy.format(amount);
        }
    }
}
