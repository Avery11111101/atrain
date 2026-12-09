package com.avery.atrain.web;

import com.avery.atrain.model.Line;
import com.avery.atrain.model.Stop;
import com.avery.atrain.sign.SignDirectionMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

import javax.imageio.ImageIO;
import javax.xml.parsers.DocumentBuilderFactory;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class StationSignboardGeneratorTest {

    @Test
    @DisplayName("去程與回程看板應正確解析上下站、終點方向與生成合法 DotGothic16 SVG")
    void testForwardAndReturnSignboardSvg() throws Exception {
        Stop s1 = new Stop("noob_hub", "NOOB車站", "world");
        Stop s2 = new Stop("red_clay", "紅土大陸站", "world");
        Stop s3 = new Stop("star_sea", "星海站", "world");
        Stop s4 = new Stop("rock_forest", "巖林站", "world");
        Stop s5 = new Stop("main_city", "主城站", "world");
        s3.setReturnGoldBlocks(List.of("10,64,10"));

        Line line = new Line("noob_line", "NOOB車站線");
        line.setColor("#00BD5E");
        line.setStopIds(List.of("noob_hub", "red_clay", "star_sea", "rock_forest", "main_city"));

        Map<String, Stop> stopMap = Map.of(
                s1.getId(), s1,
                s2.getId(), s2,
                s3.getId(), s3,
                s4.getId(), s4,
                s5.getId(), s5
        );

        StationSignboardGenerator generator = new StationSignboardGenerator();

        // 去程（預設不顯示自動生成的英文副標題，避免出現 Stop 01a4e45b Station）
        var forwardData = generator.resolveDataOffline(s3, line, stopMap, SignDirectionMode.FORWARD, null, null);
        assertEquals("星海站", forwardData.stationName());
        assertEquals("", forwardData.englishSubtitle());
        assertEquals("第一月台", forwardData.platformLabel());
        assertEquals("主城站", forwardData.directionTarget());
        assertEquals("紅土大陸站", forwardData.prevStopName());
        assertEquals("巖林站", forwardData.nextStopName());
        assertEquals("NOOB車站線", forwardData.lineName());
        assertEquals("#00BD5E", forwardData.lineColorHex());

        String forwardSvg = generator.generateSvg(forwardData);
        Document forwardDoc = parseXml(forwardSvg);
        Element root = forwardDoc.getDocumentElement();
        assertEquals("svg", root.getTagName());
        assertEquals("1000", root.getAttribute("width"));
        assertEquals("500", root.getAttribute("height"));
        assertTrue(forwardSvg.contains("DotGothic16"));
        assertTrue(forwardSvg.contains("星海站"));
        assertFalse(forwardSvg.contains("Star Sea Station"));
        assertTrue(forwardSvg.contains("#F8EC44"));
        assertTrue(forwardSvg.contains("18,362 110,324 988,324 988,400 110,400"));
        assertTrue(forwardSvg.contains("紅土大陸站"));
        assertTrue(forwardSvg.contains("巖林站"));

        // 站點設定英文站名時應自動顯示於看板下方，未設定時不顯示該欄位
        s3.setEnglishName("Star Sea");
        var stopEngData = generator.resolveDataOffline(s3, line, stopMap, SignDirectionMode.FORWARD, null, null);
        assertEquals("Star Sea", stopEngData.englishSubtitle());
        assertTrue(generator.generateSvg(stopEngData).contains("Star Sea"));

        // 明確指定副標題時應覆寫並正常顯示
        var customSubData = generator.resolveDataOffline(s3, line, stopMap, SignDirectionMode.FORWARD, null, "Star Sea Station");
        assertEquals("Star Sea Station", customSubData.englishSubtitle());
        assertTrue(generator.generateSvg(customSubData).contains("Star Sea Station"));

        // 驗證 config 字型設定（自訂 font-family、關閉 Google Fonts 與過濾注入字元）
        var customFontCfg = new StationSignboardGenerator.SignboardFontConfig("", "Noto Sans TC';alert(1)", false);
        String customFontSvg = generator.generateSvg(forwardData, customFontCfg);
        parseXml(customFontSvg);
        assertFalse(customFontSvg.contains("fonts.googleapis.com"));
        assertTrue(customFontSvg.contains("'Noto Sans TC'"));
        assertFalse(customFontSvg.contains("alert(1)"));

        // 回程（不管去回程，未覆寫時預設皆為第一月台）
        var returnData = generator.resolveDataOffline(s3, line, stopMap, SignDirectionMode.RETURN, null, null);
        assertEquals("第一月台", returnData.platformLabel());
        assertEquals("NOOB車站", returnData.directionTarget());
        assertEquals("巖林站", returnData.prevStopName());
        assertEquals("紅土大陸站", returnData.nextStopName());

        String returnSvg = generator.generateSvg(returnData);
        parseXml(returnSvg);
        assertTrue(returnSvg.contains("第一月台"));
        assertTrue(returnSvg.contains("巖林站"));
        assertTrue(returnSvg.contains("紅土大陸站"));

        // 明確覆寫月台名稱時應可自訂為第二月台
        var overridePlatformData = generator.resolveDataOffline(s3, line, stopMap, SignDirectionMode.RETURN, "第二月台", null);
        assertEquals("第二月台", overridePlatformData.platformLabel());
    }

    @Test
    @DisplayName("應生成 384x256 (2x3 地圖繪原生解析度) 合法 PNG 且特殊字元需正確 XML 跳脫")
    void testPngGenerationAndXmlEscaping() throws Exception {
        Stop s1 = new Stop("a&b_<1>", "§a中央 & <總站>", "world");
        Line line = new Line("dark", "深夜線");
        line.setColor("#111111");
        line.setStopIds(List.of("a&b_<1>"));

        StationSignboardGenerator generator = new StationSignboardGenerator();
        var data = generator.resolveDataOffline(s1, line, Map.of(s1.getId(), s1), SignDirectionMode.FORWARD, null, null);

        String svg = generator.generateSvg(data);
        parseXml(svg);
        assertTrue(svg.contains("中央 &amp; &lt;總站&gt;"));
        assertTrue(svg.contains("fill=\"#FFFFFF\""), "深色路線條文字應自動切換為白色確保對比度");

        byte[] pngBytes = generator.generatePng(data, null);
        assertTrue(pngBytes.length > 100);
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(pngBytes));
        assertNotNull(img);
        assertEquals(StationSignboardGenerator.MAP_PNG_WIDTH, img.getWidth());
        assertEquals(StationSignboardGenerator.MAP_PNG_HEIGHT, img.getHeight());

        // 確認不填滿 3x2，看板維持 2:1 (384x192) 置中，上下各 32px 範圍外為完全透明，中央看板區域為不透明
        assertEquals(0, (img.getRGB(0, 0) >>> 24) & 0xFF, "看板上方範圍外應為透明");
        assertEquals(0, (img.getRGB(0, 31) >>> 24) & 0xFF, "看板上緣外 1px 應為透明");
        assertEquals(255, (img.getRGB(192, 32) >>> 24) & 0xFF, "看板上緣內應為不透明");
        assertEquals(255, (img.getRGB(192, 128) >>> 24) & 0xFF, "看板中央區域應為不透明");
        assertEquals(0, (img.getRGB(383, 224) >>> 24) & 0xFF, "看板下緣外 1px 應為透明");
        assertEquals(0, (img.getRGB(383, 255) >>> 24) & 0xFF, "看板下方範圍外應為透明");

        // 確認內建繁體中文像素字型鏈能顯示常見看板文字（不缺字變成方框）
        var fontChain = StationSignboardGenerator.loadFontChain(null);
        assertFalse(fontChain.isEmpty());
        String sampleText = "第一月台第二月台星海站紅土大陸站巖林站主城站NOOB車站線往起點終點";
        for (int i = 0; i < sampleText.length(); ) {
            int cp = sampleText.codePointAt(i);
            boolean supported = fontChain.stream().anyMatch(f -> f.canDisplay(cp));
            assertTrue(supported, "字元應至少由字型鏈中一個字型支援: " + new String(Character.toChars(cp)));
            i += Character.charCount(cp);
        }
    }

    private static Document parseXml(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }
}
