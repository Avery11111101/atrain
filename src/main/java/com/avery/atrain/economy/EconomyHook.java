package com.avery.atrain.economy;

import org.bukkit.OfflinePlayer;

/**
 * 經濟系統掛鉤介面。
 * 隔離 Vault 等具體經濟外掛依賴，支援單元測試與未安裝經濟外掛時的優雅降級。
 */
public interface EconomyHook {

    /**
     * 經濟系統目前是否已就緒且可用。
     */
    boolean isAvailable();

    /**
     * 取得指定玩家目前的餘額。
     */
    double getBalance(OfflinePlayer player);

    /**
     * 檢查指定玩家是否擁有至少指定金額的餘額。
     */
    boolean has(OfflinePlayer player, double amount);

    /**
     * 從指定玩家帳戶扣除指定金額。
     */
    boolean withdraw(OfflinePlayer player, double amount);

    /**
     * 將指定金額存入指定玩家帳戶。
     */
    boolean deposit(OfflinePlayer player, double amount);

    /**
     * 將金額格式化為可讀顯示字串。
     */
    String format(double amount);
}
