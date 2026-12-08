package com.avery.atrain.economy;

/**
 * 乘車票價驗證與扣款結果（不可變物件）。
 *
 * @param allowed         是否允許玩家上車
 * @param charged         本次是否實際完成扣款
 * @param amount          實際扣款金額（未扣款時為 0.0，或於餘額不足時代表應付票價）
 * @param formattedAmount 格式化後的金額字串
 * @param reasonCode      結果代碼（如 {@code "OK"}, {@code "PRIVATE_DENIED"}, {@code "INSUFFICIENT_FUNDS"}, {@code "NO_ECONOMY"}）
 */
public record FareResult(
        boolean allowed,
        boolean charged,
        double amount,
        String formattedAmount,
        String reasonCode
) {
    public static final String REASON_OK = "OK";
    public static final String REASON_PRIVATE_DENIED = "PRIVATE_DENIED";
    public static final String REASON_INSUFFICIENT_FUNDS = "INSUFFICIENT_FUNDS";
    public static final String REASON_NO_ECONOMY = "NO_ECONOMY";

    public FareResult {
        amount = Double.isFinite(amount) ? Math.max(0.0, amount) : 0.0;
        formattedAmount = formattedAmount != null ? formattedAmount : "";
        reasonCode = reasonCode != null ? reasonCode : "";
    }

    public static FareResult okFree(String formattedAmount) {
        return new FareResult(true, false, 0.0, formattedAmount, REASON_OK);
    }

    public static FareResult okCharged(double amount, String formattedAmount) {
        return new FareResult(true, true, amount, formattedAmount, REASON_OK);
    }

    public static FareResult okNoEconomy(String formattedAmount) {
        return new FareResult(true, false, 0.0, formattedAmount, REASON_NO_ECONOMY);
    }

    public static FareResult denied(double amount, String formattedAmount, String reasonCode) {
        return new FareResult(false, false, amount, formattedAmount, reasonCode);
    }
}
