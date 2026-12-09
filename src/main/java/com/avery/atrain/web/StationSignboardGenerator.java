package com.avery.atrain.web;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.SignboardSettings;
import com.avery.atrain.model.Stop;
import com.avery.atrain.model.TravelDirection;
import com.avery.atrain.sign.SignDirectionMode;
import com.avery.atrain.sign.StationSignManager;
import com.avery.atrain.util.ColorUtil;
import org.bukkit.Location;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 車站看板 SVG 與 2×3 地圖繪 PNG 生成器。
 * 支援像素風字體（DotGothic16 / Fusion Pixel），可搭配 Web 預覽與 ImageFrame 插件（3×2 地圖畫框）使用。
 */
public class StationSignboardGenerator {

    /** 2×3 地圖繪原生寬度（3 格 × 128 px） */
    public static final int MAP_PNG_WIDTH = 384;
    /** 2×3 地圖繪原生高度（2 格 × 128 px） */
    public static final int MAP_PNG_HEIGHT = 256;

    /** 看板 SVG 寬度（2:1 比例，對應 392×196 等比看板） */
    public static final int SVG_WIDTH = 1000;
    /** 看板 SVG 高度（2:1 比例） */
    public static final int SVG_HEIGHT = 500;
    private static final String DEFAULT_LINE_COLOR = "#09B579";
    private static final String BUNDLED_FONT_RESOURCE = "/fonts/fusion-pixel-12px-proportional-zh_tw.ttf";

    private static final Pattern LEGACY_HEX_PATTERN = Pattern.compile("[§&]x(?:[§&][0-9a-fA-F]){6}", Pattern.CASE_INSENSITIVE);
    private static final Pattern HASH_HEX_PATTERN = Pattern.compile("[§&]#[0-9a-fA-F]{6}", Pattern.CASE_INSENSITIVE);
    private static final Pattern LEGACY_CODE_PATTERN = Pattern.compile("[§&][0-9a-fA-Fk-oK-OrRxX]");

    private static final List<String> PREFERRED_FONT_FAMILIES = List.of(
            "DotGothic16",
            "Fusion Pixel 12px Proportional zh_tw",
            "Fusion Pixel 12px Proportional TC",
            "Unifont",
            "Noto Sans CJK TC",
            "Noto Sans TC",
            "PingFang TC",
            "Microsoft JhengHei",
            "PMingLiU",
            "SimHei",
            "WenQuanYi Micro Hei",
            Font.SANS_SERIF
    );

    private static final String DEFAULT_FONT_FAMILY = "DotGothic16";
    private static final Pattern SAFE_FONT_FAMILY_CHARS = Pattern.compile("[^A-Za-z0-9_\\-\\s\\u4E00-\\u9FFF]");

    /**
     * 看板字型設定（對應 config.yml 的 signboard 區段）。
     */
    public record SignboardFontConfig(
            String fontFile,
            String fontFamily,
            boolean svgUseGoogleFonts
    ) {
        public static final SignboardFontConfig DEFAULT = new SignboardFontConfig("", DEFAULT_FONT_FAMILY, true);
    }

    private static volatile Font cachedBundledFont;
    private static volatile boolean bundledFontLoaded = false;

    private final AtrainPlugin plugin;

    /**
     * 看板樣式設定（對應預設模板或站點自訂覆寫）。
     */
    public record SignboardStyle(
            String arrowDirection,
            String bgColor,
            String borderColor,
            String platformBgColor,
            String platformTextColor,
            String titleTextColor,
            String subtitleTextColor,
            String barTextColor,
            boolean showCenterBlock,
            String centerBlockColor
    ) {
        public static final SignboardStyle DEFAULT = new SignboardStyle(
                SignboardSettings.ARROW_LEFT,
                "#FFFFFF",
                "#000000",
                "#A8A8A8",
                "#000000",
                "#000000",
                "#000000",
                null,
                true,
                "#F8EC44"
        );
    }

    /**
     * 看板渲染資料模型。
     */
    public record SignboardData(
            String stopId,
            String stationName,
            String englishSubtitle,
            String platformLabel,
            String directionTarget,
            String prevStopName,
            String nextStopName,
            String lineName,
            String lineColorHex,
            boolean isReturn,
            SignboardStyle style
    ) {
        public SignboardData(
                String stopId,
                String stationName,
                String englishSubtitle,
                String platformLabel,
                String directionTarget,
                String prevStopName,
                String nextStopName,
                String lineName,
                String lineColorHex,
                boolean isReturn
        ) {
            this(stopId, stationName, englishSubtitle, platformLabel, directionTarget,
                    prevStopName, nextStopName, lineName, lineColorHex, isReturn, SignboardStyle.DEFAULT);
        }
    }

    public StationSignboardGenerator() {
        this.plugin = null;
    }

    public StationSignboardGenerator(AtrainPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * 依插件現有站點、路線與方向模式解析看板資料。
     */
    public SignboardData resolveData(Stop stop, SignDirectionMode mode, String platformOverride, String subtitleOverride) {
        if (stop == null) {
            return null;
        }
        SignDirectionMode effectiveMode = (mode == SignDirectionMode.RETURN) ? SignDirectionMode.RETURN : SignDirectionMode.FORWARD;
        boolean isReturn = effectiveMode == SignDirectionMode.RETURN;

        Line line = null;
        String prevName = null;
        String nextName = null;

        if (plugin != null && plugin.getStationSignManager() != null) {
            Location anchor = isReturn
                    ? stop.getRailLocation(TravelDirection.REVERSE)
                    : stop.getRailLocation(TravelDirection.FORWARD);
            StationSignManager.ResolvedDisplay display = plugin.getStationSignManager().resolveDisplay(stop, effectiveMode, anchor);
            line = display.line();
            prevName = display.prevName();
            nextName = display.nextName();
        }

        Map<String, Stop> stopMap = new java.util.HashMap<>();
        if (plugin != null && plugin.getStopManager() != null) {
            for (Stop s : plugin.getStopManager().getAllStops()) {
                if (s != null && s.getId() != null) {
                    stopMap.put(s.getId(), s);
                }
            }
        }

        return buildSignboardData(stop, line, stopMap, effectiveMode, prevName, nextName, platformOverride, subtitleOverride);
    }

    /**
     * 無 Bukkit 依賴的核心資料組裝方法（供離線生成與單元測試使用）。
     */
    public SignboardData resolveDataOffline(
            Stop stop,
            Line line,
            Map<String, Stop> stopMap,
            SignDirectionMode mode,
            String platformOverride,
            String subtitleOverride
    ) {
        return resolveDataOffline(stop, line, stopMap, mode, platformOverride, subtitleOverride, null);
    }

    /**
     * 無 Bukkit 依賴的核心資料組裝方法，支援傳入預覽用的看板設定覆寫（如網頁編輯器即時預覽）。
     */
    public SignboardData resolveDataOffline(
            Stop stop,
            Line line,
            Map<String, Stop> stopMap,
            SignDirectionMode mode,
            String platformOverride,
            String subtitleOverride,
            SignboardSettings.SignboardProfile previewOverride
    ) {
        if (stop == null) {
            return null;
        }
        SignDirectionMode effectiveMode = (mode == SignDirectionMode.RETURN) ? SignDirectionMode.RETURN : SignDirectionMode.FORWARD;
        boolean isReturn = effectiveMode == SignDirectionMode.RETURN;

        String prevName = null;
        String nextName = null;
        if (line != null && line.getStopIds() != null && line.getStopIds().contains(stop.getId())) {
            TravelDirection dir = isReturn ? TravelDirection.REVERSE : TravelDirection.FORWARD;
            String prevId = line.getNextStopId(stop.getId(), isReturn ? TravelDirection.FORWARD : TravelDirection.REVERSE);
            String nextId = line.getNextStopId(stop.getId(), dir);
            prevName = resolveStopDisplayName(prevId, stopMap);
            nextName = resolveStopDisplayName(nextId, stopMap);
        } else {
            prevName = isReturn ? cleanManual(stop.getInfoNext()) : cleanManual(stop.getInfoPrev());
            nextName = isReturn ? cleanManual(stop.getInfoPrev()) : cleanManual(stop.getInfoNext());
        }

        return buildSignboardData(stop, line, stopMap, effectiveMode, prevName, nextName, platformOverride, subtitleOverride, previewOverride);
    }

    private SignboardData buildSignboardData(
            Stop stop,
            Line line,
            Map<String, Stop> stopMap,
            SignDirectionMode mode,
            String rawPrev,
            String rawNext,
            String platformOverride,
            String subtitleOverride
    ) {
        return buildSignboardData(stop, line, stopMap, mode, rawPrev, rawNext, platformOverride, subtitleOverride, null);
    }

    private SignboardData buildSignboardData(
            Stop stop,
            Line line,
            Map<String, Stop> stopMap,
            SignDirectionMode mode,
            String rawPrev,
            String rawNext,
            String platformOverride,
            String subtitleOverride,
            SignboardSettings.SignboardProfile previewOverride
    ) {
        boolean isReturn = mode == SignDirectionMode.RETURN;
        SignboardSettings.SignboardProfile profile = stop.getSignboardSettings() != null
                ? stop.getSignboardSettings().resolveEffective(mode)
                : new SignboardSettings.SignboardProfile();
        if (previewOverride != null) {
            profile = profile.mergeWith(previewOverride);
        }

        String stationName = (profile.getStationName() != null)
                ? stripColorCodes(profile.getStationName())
                : stripColorCodes(stop.getDisplayName());
        if (stationName.isBlank()) {
            stationName = stop.getId();
        }

        String subtitle;
        if (subtitleOverride != null && !subtitleOverride.isBlank()) {
            subtitle = "-".equals(subtitleOverride.trim()) || "none".equalsIgnoreCase(subtitleOverride.trim())
                    ? ""
                    : stripColorCodes(subtitleOverride);
        } else if (profile.getSubtitle() != null) {
            String subVal = profile.getSubtitle().trim();
            subtitle = ("-".equals(subVal) || "none".equalsIgnoreCase(subVal))
                    ? ""
                    : stripColorCodes(subVal);
        } else {
            subtitle = stripColorCodes(stop.getEnglishName());
        }

        String platformLabel;
        if (platformOverride != null && !platformOverride.isBlank()) {
            platformLabel = stripColorCodes(platformOverride);
        } else if (profile.getPlatformLabel() != null) {
            platformLabel = stripColorCodes(profile.getPlatformLabel());
        } else if (isReturn && !stop.getReturnGoldBlocks().isEmpty()) {
            platformLabel = "第二月台";
        } else {
            platformLabel = "第一月台";
        }

        String arrowDir = profile.getArrowDirection() != null
                ? profile.getArrowDirection()
                : SignboardSettings.ARROW_LEFT;

        String prevName = normalizeTerminalName(stripColorCodes(rawPrev), "起點");
        String nextName = normalizeTerminalName(stripColorCodes(rawNext), "終點");
        String directionTarget = resolveDirectionTarget(stop, line, stopMap, isReturn, nextName);

        // 依箭頭方向決定左右預設站名；若有手動覆寫則優先採用覆寫值
        String leftTextDefault = SignboardSettings.ARROW_RIGHT.equals(arrowDir) ? prevName : nextName;
        String rightTextDefault = SignboardSettings.ARROW_RIGHT.equals(arrowDir) ? nextName : prevName;
        String effectiveLeftText = profile.getLeftStopText() != null
                ? stripColorCodes(profile.getLeftStopText())
                : leftTextDefault;
        String effectiveRightText = profile.getRightStopText() != null
                ? stripColorCodes(profile.getRightStopText())
                : rightTextDefault;

        String lineName = (line != null && line.getDisplayName() != null && !line.getDisplayName().isBlank())
                ? stripColorCodes(line.getDisplayName())
                : "未指定路線";

        String lineColorHex = profile.getBarColor() != null
                ? profile.getBarColor()
                : resolveLineColorHex(line);

        SignboardStyle style = new SignboardStyle(
                arrowDir,
                orDefault(profile.getBgColor(), SignboardStyle.DEFAULT.bgColor()),
                orDefault(profile.getBorderColor(), SignboardStyle.DEFAULT.borderColor()),
                orDefault(profile.getPlatformBgColor(), SignboardStyle.DEFAULT.platformBgColor()),
                orDefault(profile.getPlatformTextColor(), SignboardStyle.DEFAULT.platformTextColor()),
                orDefault(profile.getTitleTextColor(), SignboardStyle.DEFAULT.titleTextColor()),
                orDefault(profile.getSubtitleTextColor(), SignboardStyle.DEFAULT.subtitleTextColor()),
                profile.getBarTextColor(),
                profile.getShowCenterBlock() == null || profile.getShowCenterBlock(),
                orDefault(profile.getCenterBlockColor(), SignboardStyle.DEFAULT.centerBlockColor())
        );

        return new SignboardData(
                stop.getId(),
                stationName,
                subtitle,
                platformLabel,
                directionTarget,
                effectiveRightText,
                effectiveLeftText,
                lineName,
                lineColorHex,
                isReturn,
                style
        );
    }

    private static String orDefault(String val, String def) {
        return (val != null && !val.isBlank()) ? val : def;
    }

    /**
     * 生成車站看板 SVG 字串（1000×500，2:1 比例）。
     */
    public String generateSvg(SignboardData data) {
        return generateSvg(data, resolveFontConfig());
    }

    /**
     * 依指定字型設定生成車站看板 SVG 字串（1000×500，2:1 比例）。
     */
    public String generateSvg(SignboardData data, SignboardFontConfig fontConfig) {
        if (data == null) {
            return "";
        }
        SignboardFontConfig cfg = (fontConfig != null) ? fontConfig : SignboardFontConfig.DEFAULT;
        String preferredFamily = sanitizeFontFamily(cfg.fontFamily());
        boolean hasSubtitle = data.englishSubtitle() != null && !data.englishSubtitle().isBlank();
        int titleFontSize = computeScaledFontSize(data.stationName(), 148, 5, 76);
        int subtitleFontSize = hasSubtitle ? computeScaledFontSize(data.englishSubtitle(), 46, 22, 24) : 0;
        int nextFontSize = computeScaledFontSize(data.nextStopName(), 44, 5, 24);
        int prevFontSize = computeScaledFontSize(data.prevStopName(), 44, 5, 24);

        SignboardStyle style = data.style() != null ? data.style() : SignboardStyle.DEFAULT;
        String arrowDir = style.arrowDirection() != null ? style.arrowDirection() : SignboardSettings.ARROW_LEFT;

        String barColor = data.lineColorHex();
        String barTextColor = (style.barTextColor() != null && !style.barTextColor().isBlank())
                ? style.barTextColor()
                : (isDarkColor(barColor) ? "#FFFFFF" : "#000000");

        StringBuilder sb = new StringBuilder(2048);
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ")
                .append(SVG_WIDTH).append(" ").append(SVG_HEIGHT)
                .append("\" width=\"").append(SVG_WIDTH).append("\" height=\"").append(SVG_HEIGHT).append("\">\n");
        sb.append("  <defs>\n");
        sb.append("    <style>\n");
        if (cfg.svgUseGoogleFonts()) {
            sb.append("      @import url('https://fonts.googleapis.com/css2?family=DotGothic16&amp;display=swap');\n");
        }
        String cjkFallback = "'" + preferredFamily + "', 'DotGothic16', 'Fusion Pixel 12px Proportional zh_tw', 'Fusion Pixel 12px Proportional TC', 'Unifont', 'Noto Sans CJK TC', 'Noto Sans TC', 'PingFang TC', 'Microsoft JhengHei', sans-serif";
        String monoFallback = "'" + preferredFamily + "', 'DotGothic16', 'Fusion Pixel 12px Proportional zh_tw', 'Fusion Pixel 12px Proportional TC', 'Unifont', 'Noto Mono', 'DejaVu Sans Mono', 'Liberation Mono', monospace";
        sb.append("      .cjk {\n");
        sb.append("        font-family: ").append(cjkFallback).append(";\n");
        sb.append("      }\n");
        sb.append("      .mono {\n");
        sb.append("        font-family: ").append(monoFallback).append(";\n");
        sb.append("      }\n");
        sb.append("    </style>\n");
        sb.append("  </defs>\n\n");

        // Background & thick border
        sb.append("  <rect x=\"0\" y=\"0\" width=\"1000\" height=\"500\" fill=\"")
                .append(escapeXml(style.bgColor())).append("\" />\n");
        sb.append("  <rect x=\"6\" y=\"6\" width=\"988\" height=\"488\" fill=\"none\" stroke=\"")
                .append(escapeXml(style.borderColor())).append("\" stroke-width=\"12\" />\n\n");

        // Top semi-ellipse dome & platform title
        sb.append("  <path d=\"M 225 12 A 275 96 0 0 0 775 12 Z\" fill=\"")
                .append(escapeXml(style.platformBgColor())).append("\" />\n");
        sb.append("  <text x=\"500\" y=\"72\" text-anchor=\"middle\" font-size=\"54\" font-weight=\"500\" letter-spacing=\"4\" fill=\"")
                .append(escapeXml(style.platformTextColor())).append("\" class=\"cjk\">")
                .append(escapeXml(data.platformLabel())).append("</text>\n\n");

        // Main station name
        sb.append("  <text x=\"500\" y=\"252\" text-anchor=\"middle\" font-size=\"").append(titleFontSize)
                .append("\" font-weight=\"700\" letter-spacing=\"10\" fill=\"")
                .append(escapeXml(style.titleTextColor())).append("\" class=\"cjk\">")
                .append(escapeXml(data.stationName())).append("</text>\n\n");

        // Directional line bar & optional center block
        switch (arrowDir) {
            case SignboardSettings.ARROW_RIGHT -> sb.append("  <polygon points=\"12,324 890,324 982,362 890,400 12,400\" fill=\"")
                    .append(escapeXml(barColor)).append("\" />\n");
            case SignboardSettings.ARROW_BOTH -> sb.append("  <polygon points=\"18,362 110,324 890,324 982,362 890,400 110,400\" fill=\"")
                    .append(escapeXml(barColor)).append("\" />\n");
            case SignboardSettings.ARROW_NONE -> sb.append("  <rect x=\"12\" y=\"324\" width=\"976\" height=\"76\" fill=\"")
                    .append(escapeXml(barColor)).append("\" />\n");
            default -> sb.append("  <polygon points=\"18,362 110,324 988,324 988,400 110,400\" fill=\"")
                    .append(escapeXml(barColor)).append("\" />\n");
        }
        if (style.showCenterBlock()) {
            sb.append("  <rect x=\"458\" y=\"324\" width=\"84\" height=\"76\" fill=\"")
                    .append(escapeXml(style.centerBlockColor())).append("\" />\n\n");
        }

        int leftTextX = (SignboardSettings.ARROW_RIGHT.equals(arrowDir) || SignboardSettings.ARROW_NONE.equals(arrowDir)) ? 36 : 130;
        int rightTextX = (SignboardSettings.ARROW_RIGHT.equals(arrowDir) || SignboardSettings.ARROW_BOTH.equals(arrowDir)) ? 870 : 964;

        // Adjacent station names inside bar
        sb.append("  <text x=\"").append(leftTextX).append("\" y=\"378\" text-anchor=\"start\" font-size=\"").append(nextFontSize)
                .append("\" font-weight=\"500\" fill=\"").append(escapeXml(barTextColor)).append("\" class=\"cjk\">")
                .append(escapeXml(data.nextStopName())).append("</text>\n");
        sb.append("  <text x=\"").append(rightTextX).append("\" y=\"378\" text-anchor=\"end\" font-size=\"").append(prevFontSize)
                .append("\" font-weight=\"500\" fill=\"").append(escapeXml(barTextColor)).append("\" class=\"cjk\">")
                .append(escapeXml(data.prevStopName())).append("</text>\n");

        // Optional English station name (hidden when not set)
        if (hasSubtitle) {
            sb.append("\n  <text x=\"500\" y=\"462\" text-anchor=\"middle\" font-size=\"").append(subtitleFontSize)
                    .append("\" font-weight=\"500\" letter-spacing=\"1\" fill=\"")
                    .append(escapeXml(style.subtitleTextColor())).append("\" class=\"mono\">")
                    .append(escapeXml(data.englishSubtitle())).append("</text>\n");
        }

        sb.append("</svg>\n");
        return sb.toString();
    }

    /**
     * 將看板資料渲染為 2×3 地圖繪原生解析度（384×256）PNG 位元組陣列，供 ImageFrame 插件載入。
     */
    public byte[] generatePng(SignboardData data) throws IOException {
        Path fontDir = (plugin != null && plugin.getDataFolder() != null)
                ? plugin.getDataFolder().toPath().resolve("fonts")
                : null;
        return generatePng(data, fontDir, resolveFontConfig());
    }

    /**
     * 將看板資料渲染為 384×256 PNG 位元組陣列，並優先從指定目錄載入自訂像素字體（如 DotGothic16-Regular.ttf）。
     */
    public byte[] generatePng(SignboardData data, Path customFontDir) throws IOException {
        return generatePng(data, customFontDir, resolveFontConfig());
    }

    /**
     * 將看板資料依指定字型設定渲染為 384×256 PNG 位元組陣列。
     */
    public byte[] generatePng(SignboardData data, Path customFontDir, SignboardFontConfig fontConfig) throws IOException {
        if (data == null) {
            return new byte[0];
        }
        BufferedImage image = new BufferedImage(MAP_PNG_WIDTH, MAP_PNG_HEIGHT, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            // 維持 2:1 原始比例（384×192）置中於 384×256 畫布，看板範圍外（上下各 32px）保留透明背景
            double scale = Math.min((double) MAP_PNG_WIDTH / SVG_WIDTH, (double) MAP_PNG_HEIGHT / SVG_HEIGHT);
            int drawW = Math.max(1, (int) Math.round(SVG_WIDTH * scale));
            int drawH = Math.max(1, (int) Math.round(SVG_HEIGHT * scale));
            int offsetX = (MAP_PNG_WIDTH - drawW) / 2;
            int offsetY = (MAP_PNG_HEIGHT - drawH) / 2;

            g.translate(offsetX, offsetY);
            g.setClip(0, 0, drawW, drawH);

            SignboardStyle style = data.style() != null ? data.style() : SignboardStyle.DEFAULT;
            String arrowDir = style.arrowDirection() != null ? style.arrowDirection() : SignboardSettings.ARROW_LEFT;

            // Background & thick border
            g.setColor(parseHexColor(style.bgColor(), Color.WHITE));
            g.fillRect(0, 0, drawW, drawH);
            int border = Math.max(4, (int) Math.round(12 * scale));
            g.setColor(parseHexColor(style.borderColor(), Color.BLACK));
            g.setStroke(new BasicStroke(border));
            g.drawRect(border / 2, border / 2, drawW - border, drawH - border);

            List<Font> fontChain = loadFontChain(customFontDir, fontConfig);
            boolean hasSubtitle = data.englishSubtitle() != null && !data.englishSubtitle().isBlank();

            // Top semi-ellipse dome & platform title
            g.setColor(parseHexColor(style.platformBgColor(), new Color(0xA8, 0xA8, 0xA8)));
            int tabX = (int) Math.round(225 * scale);
            int tabW = (int) Math.round(550 * scale);
            int tabH = (int) Math.round(192 * scale);
            int tabTop = (int) Math.round(12 * scale) - tabH / 2;
            g.fill(new Arc2D.Double(tabX, tabTop, tabW, tabH, 180, 180, Arc2D.CHORD));

            g.setColor(parseHexColor(style.platformTextColor(), Color.BLACK));
            drawCenteredText(g, fontChain, Font.PLAIN, (float) (54 * scale), data.platformLabel(),
                    drawW / 2.0f, (float) (72 * scale));

            // Main station name
            g.setColor(parseHexColor(style.titleTextColor(), Color.BLACK));
            int titleSize = computeScaledFontSize(data.stationName(), 148, 5, 76);
            drawCenteredText(g, fontChain, Font.BOLD, (float) (titleSize * scale), data.stationName(),
                    drawW / 2.0f, (float) (252 * scale));

            // Directional line bar
            Color barColor = parseHexColor(data.lineColorHex());
            Color barTextColor = (style.barTextColor() != null && !style.barTextColor().isBlank())
                    ? parseHexColor(style.barTextColor(), Color.BLACK)
                    : (isDarkColor(data.lineColorHex()) ? Color.WHITE : Color.BLACK);

            g.setColor(barColor);
            switch (arrowDir) {
                case SignboardSettings.ARROW_RIGHT -> g.fillPolygon(new Polygon(
                        new int[]{
                                (int) Math.round(12 * scale), (int) Math.round(890 * scale),
                                (int) Math.round(982 * scale), (int) Math.round(890 * scale),
                                (int) Math.round(12 * scale)
                        },
                        new int[]{
                                (int) Math.round(324 * scale), (int) Math.round(324 * scale),
                                (int) Math.round(362 * scale), (int) Math.round(400 * scale),
                                (int) Math.round(400 * scale)
                        }, 5));
                case SignboardSettings.ARROW_BOTH -> g.fillPolygon(new Polygon(
                        new int[]{
                                (int) Math.round(18 * scale), (int) Math.round(110 * scale),
                                (int) Math.round(890 * scale), (int) Math.round(982 * scale),
                                (int) Math.round(890 * scale), (int) Math.round(110 * scale)
                        },
                        new int[]{
                                (int) Math.round(362 * scale), (int) Math.round(324 * scale),
                                (int) Math.round(324 * scale), (int) Math.round(362 * scale),
                                (int) Math.round(400 * scale), (int) Math.round(400 * scale)
                        }, 6));
                case SignboardSettings.ARROW_NONE -> g.fillRect(
                        (int) Math.round(12 * scale), (int) Math.round(324 * scale),
                        (int) Math.round(976 * scale), (int) Math.round(76 * scale));
                default -> g.fillPolygon(new Polygon(
                        new int[]{
                                (int) Math.round(18 * scale), (int) Math.round(110 * scale),
                                (int) Math.round(988 * scale), (int) Math.round(988 * scale),
                                (int) Math.round(110 * scale)
                        },
                        new int[]{
                                (int) Math.round(362 * scale), (int) Math.round(324 * scale),
                                (int) Math.round(324 * scale), (int) Math.round(400 * scale),
                                (int) Math.round(400 * scale)
                        }, 5));
            }

            // Center indicator block
            if (style.showCenterBlock()) {
                g.setColor(parseHexColor(style.centerBlockColor(), new Color(0xF8, 0xEC, 0x44)));
                g.fillRect(
                        (int) Math.round(458 * scale),
                        (int) Math.round(324 * scale),
                        (int) Math.round(84 * scale),
                        (int) Math.round(76 * scale)
                );
            }

            // Adjacent station names inside arrow
            int leftTextX = (SignboardSettings.ARROW_RIGHT.equals(arrowDir) || SignboardSettings.ARROW_NONE.equals(arrowDir)) ? 36 : 130;
            int rightTextX = (SignboardSettings.ARROW_RIGHT.equals(arrowDir) || SignboardSettings.ARROW_BOTH.equals(arrowDir)) ? 870 : 964;

            g.setColor(barTextColor);
            int nextSize = computeScaledFontSize(data.nextStopName(), 44, 5, 24);
            drawLeftText(g, fontChain, Font.PLAIN, (float) (nextSize * scale), data.nextStopName(),
                    (float) (leftTextX * scale), (float) (378 * scale));

            int prevSize = computeScaledFontSize(data.prevStopName(), 44, 5, 24);
            drawRightText(g, fontChain, Font.PLAIN, (float) (prevSize * scale), data.prevStopName(),
                    (float) (rightTextX * scale), (float) (378 * scale));

            // Optional English station name (hidden when not set)
            if (hasSubtitle) {
                int subSize = computeScaledFontSize(data.englishSubtitle(), 46, 22, 24);
                g.setColor(parseHexColor(style.subtitleTextColor(), Color.BLACK));
                drawCenteredText(g, fontChain, Font.PLAIN, (float) (subSize * scale), data.englishSubtitle(),
                        drawW / 2.0f, (float) (462 * scale));
            }
        } finally {
            g.dispose();
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(image, "png", baos);
        return baos.toByteArray();
    }

    private SignboardFontConfig resolveFontConfig() {
        if (plugin == null) {
            return SignboardFontConfig.DEFAULT;
        }
        var cfg = plugin.getConfig();
        String fontFile = cfg.getString("signboard.font-file", "");
        String fontFamily = sanitizeFontFamily(cfg.getString("signboard.font-family", DEFAULT_FONT_FAMILY));
        boolean useGoogleFonts = cfg.getBoolean("signboard.svg-use-google-fonts", true);
        return new SignboardFontConfig(fontFile == null ? "" : fontFile.trim(), fontFamily, useGoogleFonts);
    }

    private static String sanitizeFontFamily(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_FONT_FAMILY;
        }
        String cleaned = SAFE_FONT_FAMILY_CHARS.matcher(raw.trim()).replaceAll("").trim();
        return cleaned.isEmpty() ? DEFAULT_FONT_FAMILY : cleaned;
    }

    static List<Font> loadFontChain(Path customFontDir) {
        return loadFontChain(customFontDir, SignboardFontConfig.DEFAULT);
    }

    static List<Font> loadFontChain(Path customFontDir, SignboardFontConfig fontConfig) {
        SignboardFontConfig cfg = (fontConfig != null) ? fontConfig : SignboardFontConfig.DEFAULT;
        List<Font> chain = new ArrayList<>();
        GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
        Set<String> available = Set.of(ge.getAvailableFontFamilyNames());

        // 1. config.yml 指定之字型檔優先載入（plugins/atrain/fonts/<font-file>，阻擋路徑穿越）
        Path preferredFontPath = null;
        if (customFontDir != null && Files.isDirectory(customFontDir) && cfg.fontFile() != null && !cfg.fontFile().isBlank()) {
            Path safeName = Path.of(cfg.fontFile().trim()).getFileName();
            if (safeName != null) {
                Path candidate = customFontDir.resolve(safeName).normalize();
                if (candidate.startsWith(customFontDir.normalize()) && Files.isRegularFile(candidate)) {
                    try {
                        Font loaded = Font.createFont(Font.TRUETYPE_FONT, candidate.toFile());
                        ge.registerFont(loaded);
                        chain.add(loaded);
                        preferredFontPath = candidate;
                    } catch (Exception ignored) {}
                }
            }
        }

        // 2. 自訂字型目錄其餘字型（plugins/atrain/fonts/*.ttf|*.otf）
        if (customFontDir != null && Files.isDirectory(customFontDir)) {
            try (Stream<Path> files = Files.list(customFontDir)) {
                List<Path> fontFiles = files
                        .filter(Files::isRegularFile)
                        .filter(p -> {
                            String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
                            return name.endsWith(".ttf") || name.endsWith(".otf");
                        })
                        .sorted()
                        .toList();
                for (Path fontFile : fontFiles) {
                    if (preferredFontPath != null && fontFile.normalize().equals(preferredFontPath)) {
                        continue;
                    }
                    try {
                        Font loaded = Font.createFont(Font.TRUETYPE_FONT, fontFile.toFile());
                        ge.registerFont(loaded);
                        chain.add(loaded);
                    } catch (Exception ignored) {}
                }
            } catch (IOException ignored) {}
        }

        // 3. 若服主於 config.yml 指定了系統已安裝的 font-family，則優先於內建字型
        String configuredFamily = sanitizeFontFamily(cfg.fontFamily());
        if (available.contains(configuredFamily)) {
            chain.add(new Font(configuredFamily, Font.PLAIN, 16));
        }

        // 4. 插件內建像素字型（Fusion Pixel 12px Proportional zh_tw，SIL OFL 1.1）
        Font bundled = getBundledFont();
        if (bundled != null) {
            chain.add(bundled);
        }

        // 5. 系統已安裝之像素／CJK 字型作為回退
        for (String family : PREFERRED_FONT_FAMILIES) {
            if (!family.equals(configuredFamily) && available.contains(family)) {
                chain.add(new Font(family, Font.PLAIN, 16));
            }
        }

        if (chain.isEmpty()) {
            chain.add(new Font(Font.SANS_SERIF, Font.PLAIN, 16));
        }
        return chain;
    }

    private static Font getBundledFont() {
        if (bundledFontLoaded) {
            return cachedBundledFont;
        }
        synchronized (StationSignboardGenerator.class) {
            if (bundledFontLoaded) {
                return cachedBundledFont;
            }
            try (InputStream in = StationSignboardGenerator.class.getResourceAsStream(BUNDLED_FONT_RESOURCE)) {
                if (in != null) {
                    Font loaded = Font.createFont(Font.TRUETYPE_FONT, in);
                    GraphicsEnvironment.getLocalGraphicsEnvironment().registerFont(loaded);
                    cachedBundledFont = loaded;
                }
            } catch (Exception ignored) {
            } finally {
                bundledFontLoaded = true;
            }
            return cachedBundledFont;
        }
    }

    private record TextRun(String text, Font font) {}

    private static Font resolveFontForCodePoint(List<Font> fontChain, int codePoint, int style, float size) {
        float effectiveSize = Math.max(8.0f, size);
        for (Font base : fontChain) {
            if (base != null && base.canDisplay(codePoint)) {
                return base.deriveFont(style, effectiveSize);
            }
        }
        for (Font sysFont : GraphicsEnvironment.getLocalGraphicsEnvironment().getAllFonts()) {
            if (sysFont.canDisplay(codePoint)) {
                return sysFont.deriveFont(style, effectiveSize);
            }
        }
        return fontChain.get(0).deriveFont(style, effectiveSize);
    }

    private static List<TextRun> splitFontRuns(List<Font> fontChain, int style, float size, String text) {
        List<TextRun> runs = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return runs;
        }
        StringBuilder current = new StringBuilder();
        Font currentFont = null;
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            int charCount = Character.charCount(cp);
            Font matched = resolveFontForCodePoint(fontChain, cp, style, size);
            if (currentFont != null && !currentFont.equals(matched)) {
                runs.add(new TextRun(current.toString(), currentFont));
                current.setLength(0);
            }
            currentFont = matched;
            current.appendCodePoint(cp);
            i += charCount;
        }
        if (!current.isEmpty() && currentFont != null) {
            runs.add(new TextRun(current.toString(), currentFont));
        }
        return runs;
    }

    private static void drawCenteredText(Graphics2D g, List<Font> fontChain, int style, float size, String text, float cx, float baselineY) {
        if (text == null || text.isBlank()) {
            return;
        }
        List<TextRun> runs = splitFontRuns(fontChain, style, size, text);
        float totalWidth = 0.0f;
        for (TextRun run : runs) {
            FontMetrics fm = g.getFontMetrics(run.font());
            totalWidth += fm.stringWidth(run.text());
        }
        float cursorX = cx - totalWidth / 2.0f;
        for (TextRun run : runs) {
            g.setFont(run.font());
            g.drawString(run.text(), cursorX, baselineY);
            cursorX += g.getFontMetrics(run.font()).stringWidth(run.text());
        }
    }

    private static void drawLeftText(Graphics2D g, List<Font> fontChain, int style, float size, String text, float x, float baselineY) {
        if (text == null || text.isBlank()) {
            return;
        }
        float cursorX = x;
        for (TextRun run : splitFontRuns(fontChain, style, size, text)) {
            g.setFont(run.font());
            g.drawString(run.text(), cursorX, baselineY);
            cursorX += g.getFontMetrics(run.font()).stringWidth(run.text());
        }
    }

    private static void drawRightText(Graphics2D g, List<Font> fontChain, int style, float size, String text, float rightX, float baselineY) {
        if (text == null || text.isBlank()) {
            return;
        }
        List<TextRun> runs = splitFontRuns(fontChain, style, size, text);
        float totalWidth = 0.0f;
        for (TextRun run : runs) {
            totalWidth += g.getFontMetrics(run.font()).stringWidth(run.text());
        }
        float cursorX = rightX - totalWidth;
        for (TextRun run : runs) {
            g.setFont(run.font());
            g.drawString(run.text(), cursorX, baselineY);
            cursorX += g.getFontMetrics(run.font()).stringWidth(run.text());
        }
    }

    private String resolveDirectionTarget(Stop stop, Line line, Map<String, Stop> stopMap, boolean isReturn, String fallbackNext) {
        if (line != null && line.getStopIds() != null && !line.getStopIds().isEmpty()) {
            if (line.isCircular()) {
                return "環線";
            }
            List<String> ids = line.getStopIds();
            String terminusId = isReturn ? ids.get(0) : ids.get(ids.size() - 1);
            if (terminusId != null && terminusId.equals(stop.getId())) {
                return "終點站";
            }
            String terminusName = resolveStopDisplayName(terminusId, stopMap);
            if (terminusName != null && !terminusName.isBlank()) {
                return terminusName;
            }
        }
        if (fallbackNext != null && !fallbackNext.isBlank() && !"終點".equals(fallbackNext) && !"起點".equals(fallbackNext)) {
            return fallbackNext;
        }
        return stripColorCodes(stop.getDisplayName());
    }

    private static String resolveStopDisplayName(String stopId, Map<String, Stop> stopMap) {
        if (stopId == null || stopId.isBlank()) {
            return null;
        }
        if (stopMap != null) {
            Stop target = stopMap.get(stopId);
            if (target != null && target.getDisplayName() != null && !target.getDisplayName().isBlank()) {
                return stripColorCodes(target.getDisplayName());
            }
        }
        return stopId;
    }

    private static String resolveLineColorHex(Line line) {
        if (line == null || line.getColor() == null || line.getColor().isBlank()) {
            return DEFAULT_LINE_COLOR;
        }
        int[] rgba = ColorUtil.parseRgba(line.getColor());
        return String.format(Locale.ROOT, "#%02X%02X%02X", rgba[0], rgba[1], rgba[2]);
    }

    private static Color parseHexColor(String hex) {
        return parseHexColor(hex, new Color(0x09, 0xB5, 0x79));
    }

    private static Color parseHexColor(String hex, Color fallback) {
        if (hex == null || hex.isBlank()) {
            return fallback;
        }
        try {
            return Color.decode(hex);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean isDarkColor(String hex) {
        Color c = parseHexColor(hex);
        double luminance = (0.299 * c.getRed() + 0.587 * c.getGreen() + 0.114 * c.getBlue()) / 255.0;
        return luminance < 0.30;
    }

    private static int computeScaledFontSize(String text, int baseSize, int thresholdChars, int minSize) {
        if (text == null || text.length() <= thresholdChars) {
            return baseSize;
        }
        int scaled = (int) Math.round((double) baseSize * thresholdChars / text.length());
        return Math.max(minSize, Math.min(baseSize, scaled));
    }

    private static String normalizeTerminalName(String name, String fallback) {
        if (name == null || name.isBlank() || "-".equals(name)) {
            return fallback;
        }
        return name;
    }

    private static String cleanManual(String val) {
        if (val == null || val.isBlank() || "-".equals(val)) {
            return null;
        }
        return val;
    }

    static String stripColorCodes(String input) {
        if (input == null) {
            return "";
        }
        String out = LEGACY_HEX_PATTERN.matcher(input).replaceAll("");
        out = HASH_HEX_PATTERN.matcher(out).replaceAll("");
        out = LEGACY_CODE_PATTERN.matcher(out).replaceAll("");
        return out.trim();
    }

    private static String escapeXml(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&apos;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }
}
