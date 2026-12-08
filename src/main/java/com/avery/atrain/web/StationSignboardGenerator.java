package com.avery.atrain.web;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.model.Line;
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

    /** 看板 SVG 寬度 */
    public static final int SVG_WIDTH = 3196;
    /** 看板 SVG 高度 */
    public static final int SVG_HEIGHT = 392;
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
            boolean isReturn
    ) {}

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

        return buildSignboardData(stop, line, stopMap, effectiveMode, prevName, nextName, platformOverride, subtitleOverride);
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
        boolean isReturn = mode == SignDirectionMode.RETURN;
        String stationName = stripColorCodes(stop.getDisplayName());
        if (stationName.isBlank()) {
            stationName = stop.getId();
        }

        String subtitle;
        if (subtitleOverride != null && !subtitleOverride.isBlank()) {
            subtitle = stripColorCodes(subtitleOverride);
        } else {
            subtitle = stripColorCodes(stop.getEnglishName());
        }

        String platformLabel;
        if (platformOverride != null && !platformOverride.isBlank()) {
            platformLabel = stripColorCodes(platformOverride);
        } else if (isReturn && !stop.getReturnGoldBlocks().isEmpty()) {
            platformLabel = "第二月台";
        } else {
            platformLabel = "第一月台";
        }

        String prevName = normalizeTerminalName(stripColorCodes(rawPrev), "起點");
        String nextName = normalizeTerminalName(stripColorCodes(rawNext), "終點");
        String directionTarget = resolveDirectionTarget(stop, line, stopMap, isReturn, nextName);

        String lineName = (line != null && line.getDisplayName() != null && !line.getDisplayName().isBlank())
                ? stripColorCodes(line.getDisplayName())
                : "未指定路線";

        String lineColorHex = resolveLineColorHex(line);

        return new SignboardData(
                stop.getId(),
                stationName,
                subtitle,
                platformLabel,
                directionTarget,
                prevName,
                nextName,
                lineName,
                lineColorHex,
                isReturn
        );
    }

    /**
     * 生成車站看板 SVG 字串（3196×392）。
     */
    public String generateSvg(SignboardData data) {
        return generateSvg(data, resolveFontConfig());
    }

    /**
     * 依指定字型設定生成車站看板 SVG 字串（3196×392）。
     */
    public String generateSvg(SignboardData data, SignboardFontConfig fontConfig) {
        if (data == null) {
            return "";
        }
        SignboardFontConfig cfg = (fontConfig != null) ? fontConfig : SignboardFontConfig.DEFAULT;
        String preferredFamily = sanitizeFontFamily(cfg.fontFamily());
        boolean hasSubtitle = data.englishSubtitle() != null && !data.englishSubtitle().isBlank();
        int titleFontSize = computeScaledFontSize(data.stationName(), 112, 16, 60);
        int subtitleFontSize = hasSubtitle ? computeScaledFontSize(data.englishSubtitle(), 36, 48, 20) : 0;
        int nextFontSize = computeScaledFontSize(data.nextStopName(), 40, 16, 22);
        int prevFontSize = computeScaledFontSize(data.prevStopName(), 40, 16, 22);

        String barColor = data.lineColorHex();
        String barTextColor = isDarkColor(barColor) ? "#FFFFFF" : "#000000";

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

        // White background & thick black border
        sb.append("  <rect x=\"0\" y=\"0\" width=\"").append(SVG_WIDTH).append("\" height=\"").append(SVG_HEIGHT).append("\" fill=\"#FFFFFF\" />\n");
        sb.append("  <rect x=\"5\" y=\"5\" width=\"").append(SVG_WIDTH - 10).append("\" height=\"").append(SVG_HEIGHT - 10).append("\" fill=\"none\" stroke=\"#000000\" stroke-width=\"10\" />\n\n");

        // Top gray semi-ellipse dome & platform title
        sb.append("  <path d=\"M 1348 10 A 250 74 0 0 0 1848 10 Z\" fill=\"#A8A8A8\" />\n");
        sb.append("  <text x=\"1598\" y=\"64\" text-anchor=\"middle\" font-size=\"44\" font-weight=\"500\" letter-spacing=\"4\" fill=\"#000000\" class=\"cjk\">")
                .append(escapeXml(data.platformLabel())).append("</text>\n\n");

        // Main station name
        sb.append("  <text x=\"1598\" y=\"196\" text-anchor=\"middle\" font-size=\"").append(titleFontSize)
                .append("\" font-weight=\"700\" letter-spacing=\"10\" fill=\"#000000\" class=\"cjk\">")
                .append(escapeXml(data.stationName())).append("</text>\n\n");

        // Directional line arrow pointing left & yellow center block
        sb.append("  <polygon points=\"24,272 116,236 3176,236 3176,308 116,308\" fill=\"")
                .append(escapeXml(barColor)).append("\" />\n");
        sb.append("  <rect x=\"1548\" y=\"236\" width=\"100\" height=\"72\" fill=\"#F8EC44\" />\n\n");

        // Adjacent station names inside arrow (left = next stop in travel dir, right = prev stop)
        sb.append("  <text x=\"140\" y=\"286\" text-anchor=\"start\" font-size=\"").append(nextFontSize)
                .append("\" font-weight=\"500\" fill=\"").append(barTextColor).append("\" class=\"cjk\">")
                .append(escapeXml(data.nextStopName())).append("</text>\n");
        sb.append("  <text x=\"3146\" y=\"286\" text-anchor=\"end\" font-size=\"").append(prevFontSize)
                .append("\" font-weight=\"500\" fill=\"").append(barTextColor).append("\" class=\"cjk\">")
                .append(escapeXml(data.prevStopName())).append("</text>\n");

        // Optional English station name (hidden when not set)
        if (hasSubtitle) {
            sb.append("\n  <text x=\"1598\" y=\"358\" text-anchor=\"middle\" font-size=\"").append(subtitleFontSize)
                    .append("\" font-weight=\"500\" letter-spacing=\"1\" fill=\"#000000\" class=\"mono\">")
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

            // 維持 3196×392 原始比例置中於 384×256 畫布，看板範圍外保留透明背景
            double scale = Math.min((double) MAP_PNG_WIDTH / SVG_WIDTH, (double) MAP_PNG_HEIGHT / SVG_HEIGHT);
            int drawW = Math.max(1, (int) Math.round(SVG_WIDTH * scale));
            int drawH = Math.max(1, (int) Math.round(SVG_HEIGHT * scale));
            int offsetX = (MAP_PNG_WIDTH - drawW) / 2;
            int offsetY = (MAP_PNG_HEIGHT - drawH) / 2;

            g.translate(offsetX, offsetY);
            g.setClip(0, 0, drawW, drawH);

            // White background & black border
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, drawW, drawH);
            int border = Math.max(2, (int) Math.round(10 * scale));
            g.setColor(Color.BLACK);
            g.setStroke(new BasicStroke(border));
            g.drawRect(border / 2, border / 2, drawW - border, drawH - border);

            List<Font> fontChain = loadFontChain(customFontDir, fontConfig);
            boolean hasSubtitle = data.englishSubtitle() != null && !data.englishSubtitle().isBlank();

            // Top gray semi-ellipse dome & platform title
            g.setColor(new Color(0xA8, 0xA8, 0xA8));
            int tabX = (int) Math.round(1348 * scale);
            int tabW = (int) Math.round(500 * scale);
            int tabH = (int) Math.round(148 * scale);
            int tabTop = (int) Math.round(10 * scale) - tabH / 2;
            g.fill(new Arc2D.Double(tabX, tabTop, tabW, tabH, 180, 180, Arc2D.CHORD));

            g.setColor(Color.BLACK);
            drawCenteredText(g, fontChain, Font.PLAIN, (float) (44 * scale), data.platformLabel(),
                    drawW / 2.0f, (float) (64 * scale));

            // Main station name
            int titleSize = computeScaledFontSize(data.stationName(), 112, 16, 60);
            drawCenteredText(g, fontChain, Font.BOLD, (float) (titleSize * scale), data.stationName(),
                    drawW / 2.0f, (float) (196 * scale));

            // Directional line arrow pointing left
            Color barColor = parseHexColor(data.lineColorHex());
            Color barTextColor = isDarkColor(data.lineColorHex()) ? Color.WHITE : Color.BLACK;
            Polygon arrowBar = new Polygon(
                    new int[]{
                            (int) Math.round(24 * scale),
                            (int) Math.round(116 * scale),
                            (int) Math.round(3176 * scale),
                            (int) Math.round(3176 * scale),
                            (int) Math.round(116 * scale)
                    },
                    new int[]{
                            (int) Math.round(272 * scale),
                            (int) Math.round(236 * scale),
                            (int) Math.round(236 * scale),
                            (int) Math.round(308 * scale),
                            (int) Math.round(308 * scale)
                    },
                    5
            );
            g.setColor(barColor);
            g.fillPolygon(arrowBar);

            // Yellow center indicator block
            g.setColor(new Color(0xF8, 0xEC, 0x44));
            g.fillRect(
                    (int) Math.round(1548 * scale),
                    (int) Math.round(236 * scale),
                    (int) Math.round(100 * scale),
                    (int) Math.round(72 * scale)
            );

            // Adjacent station names inside arrow
            g.setColor(barTextColor);
            int nextSize = computeScaledFontSize(data.nextStopName(), 40, 16, 22);
            drawLeftText(g, fontChain, Font.PLAIN, (float) (nextSize * scale), data.nextStopName(),
                    (float) (140 * scale), (float) (286 * scale));

            int prevSize = computeScaledFontSize(data.prevStopName(), 40, 16, 22);
            drawRightText(g, fontChain, Font.PLAIN, (float) (prevSize * scale), data.prevStopName(),
                    (float) (3146 * scale), (float) (286 * scale));

            // Optional English station name (hidden when not set)
            if (hasSubtitle) {
                int subSize = computeScaledFontSize(data.englishSubtitle(), 36, 48, 20);
                g.setColor(Color.BLACK);
                drawCenteredText(g, fontChain, Font.PLAIN, (float) (subSize * scale), data.englishSubtitle(),
                        drawW / 2.0f, (float) (358 * scale));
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
        try {
            return Color.decode(hex);
        } catch (NumberFormatException e) {
            return new Color(0x09, 0xB5, 0x79);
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
