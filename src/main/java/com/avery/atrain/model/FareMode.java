package com.avery.atrain.model;

import java.util.Locale;

/** 車站票價計費模式 */
public enum FareMode {
    FREE,
    FLAT,
    PER_BLOCK;

    public static FareMode fromString(String raw) {
        if (raw == null || raw.isBlank()) return FREE;
        try {
            return FareMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return FREE;
        }
    }
}
