package com.avery.atrain.model;

import com.avery.atrain.sign.SignDirectionMode;

import java.util.Objects;

/**
 * 車站 SVG / PNG 看板自訂樣式設定。
 * 支援共用預設（defaultProfile）以及去程（forwardProfile）/ 回程（returnProfile）覆寫；
 * 任何欄位為 null 或空白（或 "auto"）時，代表使用系統預設模板與自動計算資料。
 */
public class SignboardSettings {

    public static final String ARROW_AUTO = "auto";
    public static final String ARROW_LEFT = "left";
    public static final String ARROW_RIGHT = "right";
    public static final String ARROW_BOTH = "both";
    public static final String ARROW_NONE = "none";

    private SignboardProfile defaultProfile = new SignboardProfile();
    private SignboardProfile forwardProfile = new SignboardProfile();
    private SignboardProfile returnProfile = new SignboardProfile();

    public SignboardProfile getDefaultProfile() {
        return defaultProfile;
    }

    public void setDefaultProfile(SignboardProfile defaultProfile) {
        this.defaultProfile = defaultProfile != null ? defaultProfile : new SignboardProfile();
    }

    public SignboardProfile getForwardProfile() {
        return forwardProfile;
    }

    public void setForwardProfile(SignboardProfile forwardProfile) {
        this.forwardProfile = forwardProfile != null ? forwardProfile : new SignboardProfile();
    }

    public SignboardProfile getReturnProfile() {
        return returnProfile;
    }

    public void setReturnProfile(SignboardProfile returnProfile) {
        this.returnProfile = returnProfile != null ? returnProfile : new SignboardProfile();
    }

    public SignboardProfile getProfile(String scope) {
        if ("forward".equalsIgnoreCase(scope)) return forwardProfile;
        if ("return".equalsIgnoreCase(scope)) return returnProfile;
        return defaultProfile;
    }

    /**
     * 依指定行駛方向合併預設設定與方向特定覆寫，回傳最終有效設定。
     */
    public SignboardProfile resolveEffective(SignDirectionMode mode) {
        SignboardProfile dirProfile = (mode == SignDirectionMode.RETURN) ? returnProfile : forwardProfile;
        return defaultProfile.mergeWith(dirProfile);
    }

    public boolean isAllAuto() {
        return defaultProfile.isAllAuto() && forwardProfile.isAllAuto() && returnProfile.isAllAuto();
    }

    public SignboardSettings copy() {
        SignboardSettings copy = new SignboardSettings();
        copy.setDefaultProfile(defaultProfile.copy());
        copy.setForwardProfile(forwardProfile.copy());
        copy.setReturnProfile(returnProfile.copy());
        return copy;
    }

    /**
     * 單一作用域（default / forward / return）的看板元件設定。
     * 欄位為 null 代表繼承上一層或使用 auto 預設值。
     */
    public static class SignboardProfile {
        private String arrowDirection;      // auto, left, right, both, none
        private String platformLabel;       // 覆寫月台標籤（如 第一月台）
        private String stationName;         // 覆寫主站名
        private String subtitle;            // 覆寫副標題（"-" 或 "none" 可強制隱藏）
        private String leftStopText;        // 覆寫箭頭條左側站名
        private String rightStopText;       // 覆寫箭頭條右側站名
        private String bgColor;             // 背景色 #RRGGBB
        private String borderColor;         // 外框色 #RRGGBB
        private String platformBgColor;     // 月台標籤底色 #RRGGBB
        private String platformTextColor;   // 月台標籤字色 #RRGGBB
        private String titleTextColor;      // 主站名字色 #RRGGBB
        private String subtitleTextColor;   // 副標題字色 #RRGGBB
        private String barColor;            // 路線箭頭條顏色 #RRGGBB
        private String barTextColor;        // 路線箭頭條字色 #RRGGBB
        private Boolean showCenterBlock;    // 是否顯示中央黃色方塊（null = auto/true）
        private String centerBlockColor;    // 中央方塊顏色 #RRGGBB

        public String getArrowDirection() { return arrowDirection; }
        public void setArrowDirection(String arrowDirection) { this.arrowDirection = normalizeArrow(arrowDirection); }

        public String getPlatformLabel() { return platformLabel; }
        public void setPlatformLabel(String platformLabel) { this.platformLabel = normalizeAutoText(platformLabel); }

        public String getStationName() { return stationName; }
        public void setStationName(String stationName) { this.stationName = normalizeAutoText(stationName); }

        public String getSubtitle() { return subtitle; }
        public void setSubtitle(String subtitle) { this.subtitle = normalizeAutoTextAllowDash(subtitle); }

        public String getLeftStopText() { return leftStopText; }
        public void setLeftStopText(String leftStopText) { this.leftStopText = normalizeAutoText(leftStopText); }

        public String getRightStopText() { return rightStopText; }
        public void setRightStopText(String rightStopText) { this.rightStopText = normalizeAutoText(rightStopText); }

        public String getBgColor() { return bgColor; }
        public void setBgColor(String bgColor) { this.bgColor = normalizeHexColor(bgColor); }

        public String getBorderColor() { return borderColor; }
        public void setBorderColor(String borderColor) { this.borderColor = normalizeHexColor(borderColor); }

        public String getPlatformBgColor() { return platformBgColor; }
        public void setPlatformBgColor(String platformBgColor) { this.platformBgColor = normalizeHexColor(platformBgColor); }

        public String getPlatformTextColor() { return platformTextColor; }
        public void setPlatformTextColor(String platformTextColor) { this.platformTextColor = normalizeHexColor(platformTextColor); }

        public String getTitleTextColor() { return titleTextColor; }
        public void setTitleTextColor(String titleTextColor) { this.titleTextColor = normalizeHexColor(titleTextColor); }

        public String getSubtitleTextColor() { return subtitleTextColor; }
        public void setSubtitleTextColor(String subtitleTextColor) { this.subtitleTextColor = normalizeHexColor(subtitleTextColor); }

        public String getBarColor() { return barColor; }
        public void setBarColor(String barColor) { this.barColor = normalizeHexColor(barColor); }

        public String getBarTextColor() { return barTextColor; }
        public void setBarTextColor(String barTextColor) { this.barTextColor = normalizeHexColor(barTextColor); }

        public Boolean getShowCenterBlock() { return showCenterBlock; }
        public void setShowCenterBlock(Boolean showCenterBlock) { this.showCenterBlock = showCenterBlock; }

        public String getCenterBlockColor() { return centerBlockColor; }
        public void setCenterBlockColor(String centerBlockColor) { this.centerBlockColor = normalizeHexColor(centerBlockColor); }

        public SignboardProfile mergeWith(SignboardProfile override) {
            SignboardProfile out = this.copy();
            if (override == null) return out;
            if (override.arrowDirection != null) out.arrowDirection = override.arrowDirection;
            if (override.platformLabel != null) out.platformLabel = override.platformLabel;
            if (override.stationName != null) out.stationName = override.stationName;
            if (override.subtitle != null) out.subtitle = override.subtitle;
            if (override.leftStopText != null) out.leftStopText = override.leftStopText;
            if (override.rightStopText != null) out.rightStopText = override.rightStopText;
            if (override.bgColor != null) out.bgColor = override.bgColor;
            if (override.borderColor != null) out.borderColor = override.borderColor;
            if (override.platformBgColor != null) out.platformBgColor = override.platformBgColor;
            if (override.platformTextColor != null) out.platformTextColor = override.platformTextColor;
            if (override.titleTextColor != null) out.titleTextColor = override.titleTextColor;
            if (override.subtitleTextColor != null) out.subtitleTextColor = override.subtitleTextColor;
            if (override.barColor != null) out.barColor = override.barColor;
            if (override.barTextColor != null) out.barTextColor = override.barTextColor;
            if (override.showCenterBlock != null) out.showCenterBlock = override.showCenterBlock;
            if (override.centerBlockColor != null) out.centerBlockColor = override.centerBlockColor;
            return out;
        }

        public boolean isAllAuto() {
            return arrowDirection == null
                    && platformLabel == null
                    && stationName == null
                    && subtitle == null
                    && leftStopText == null
                    && rightStopText == null
                    && bgColor == null
                    && borderColor == null
                    && platformBgColor == null
                    && platformTextColor == null
                    && titleTextColor == null
                    && subtitleTextColor == null
                    && barColor == null
                    && barTextColor == null
                    && showCenterBlock == null
                    && centerBlockColor == null;
        }

        public SignboardProfile copy() {
            SignboardProfile p = new SignboardProfile();
            p.arrowDirection = this.arrowDirection;
            p.platformLabel = this.platformLabel;
            p.stationName = this.stationName;
            p.subtitle = this.subtitle;
            p.leftStopText = this.leftStopText;
            p.rightStopText = this.rightStopText;
            p.bgColor = this.bgColor;
            p.borderColor = this.borderColor;
            p.platformBgColor = this.platformBgColor;
            p.platformTextColor = this.platformTextColor;
            p.titleTextColor = this.titleTextColor;
            p.subtitleTextColor = this.subtitleTextColor;
            p.barColor = this.barColor;
            p.barTextColor = this.barTextColor;
            p.showCenterBlock = this.showCenterBlock;
            p.centerBlockColor = this.centerBlockColor;
            return p;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof SignboardProfile that)) return false;
            return Objects.equals(arrowDirection, that.arrowDirection)
                    && Objects.equals(platformLabel, that.platformLabel)
                    && Objects.equals(stationName, that.stationName)
                    && Objects.equals(subtitle, that.subtitle)
                    && Objects.equals(leftStopText, that.leftStopText)
                    && Objects.equals(rightStopText, that.rightStopText)
                    && Objects.equals(bgColor, that.bgColor)
                    && Objects.equals(borderColor, that.borderColor)
                    && Objects.equals(platformBgColor, that.platformBgColor)
                    && Objects.equals(platformTextColor, that.platformTextColor)
                    && Objects.equals(titleTextColor, that.titleTextColor)
                    && Objects.equals(subtitleTextColor, that.subtitleTextColor)
                    && Objects.equals(barColor, that.barColor)
                    && Objects.equals(barTextColor, that.barTextColor)
                    && Objects.equals(showCenterBlock, that.showCenterBlock)
                    && Objects.equals(centerBlockColor, that.centerBlockColor);
        }

        @Override
        public int hashCode() {
            return Objects.hash(arrowDirection, platformLabel, stationName, subtitle,
                    leftStopText, rightStopText, bgColor, borderColor,
                    platformBgColor, platformTextColor, titleTextColor, subtitleTextColor,
                    barColor, barTextColor, showCenterBlock, centerBlockColor);
        }

        public static String normalizeArrow(String raw) {
            if (raw == null) return null;
            String t = raw.trim().toLowerCase(java.util.Locale.ROOT);
            if (t.isEmpty() || ARROW_AUTO.equals(t)) return null;
            return switch (t) {
                case ARROW_LEFT, ARROW_RIGHT, ARROW_BOTH, ARROW_NONE -> t;
                default -> null;
            };
        }

        private static String normalizeAutoText(String raw) {
            if (raw == null) return null;
            String t = raw.trim();
            if (t.isEmpty() || "auto".equalsIgnoreCase(t)) return null;
            return t;
        }

        private static String normalizeAutoTextAllowDash(String raw) {
            if (raw == null) return null;
            String t = raw.trim();
            if (t.isEmpty() || "auto".equalsIgnoreCase(t)) return null;
            return t;
        }

        public static String normalizeHexColor(String raw) {
            if (raw == null) return null;
            String t = raw.trim();
            if (t.isEmpty() || "auto".equalsIgnoreCase(t)) return null;
            if (!t.startsWith("#")) t = "#" + t;
            if (t.matches("^#[0-9a-fA-F]{6}$")) {
                return t.toUpperCase(java.util.Locale.ROOT);
            }
            return null;
        }
    }
}
