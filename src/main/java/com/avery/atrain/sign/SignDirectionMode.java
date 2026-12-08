package com.avery.atrain.sign;

import java.util.Locale;

/**
 * 車站看板方向解析模式。
 */
public enum SignDirectionMode {
    /** 依告示牌所在月台位置自動判定去/回程 */
    AUTO,
    /** 強制顯示去程資訊 */
    FORWARD,
    /** 強制顯示回程資訊 */
    RETURN;

    /**
     * 將輸入字串解析為看板方向模式，無法辨識或為空時回傳 {@link #AUTO}。
     */
    public static SignDirectionMode fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return AUTO;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "forward", "fwd", "f", "去程" -> FORWARD;
            case "return", "reverse", "ret", "rev", "r", "回程" -> RETURN;
            default -> AUTO;
        };
    }
}
