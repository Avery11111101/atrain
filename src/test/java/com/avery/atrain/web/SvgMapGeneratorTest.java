package com.avery.atrain.web;

import com.avery.atrain.model.FareMode;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.RoutePoint;
import com.avery.atrain.model.Stop;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class SvgMapGeneratorTest {

    @Test
    @DisplayName("無車站資料時應回傳合法空白 SVG（1200x800）與提示文字")
    void testEmptyDataProducesValidSvg() throws Exception {
        SvgMapGenerator generator = new SvgMapGenerator();
        String svg = generator.generateSvg(List.of(), List.of(), null);

        Document doc = parseXml(svg);
        Element root = doc.getDocumentElement();
        assertEquals("svg", root.getTagName());
        assertEquals("1200", root.getAttribute("width"));
        assertEquals("800", root.getAttribute("height"));
        assertEquals("0 0 1200 800", root.getAttribute("viewBox"));
        assertTrue(svg.contains("#0f172a"));
        assertTrue(svg.contains("目前尚無可顯示的車站座標資料"));
    }

    @Test
    @DisplayName("多站點、多路線、軌跡曲線與含特殊字元站名應產生合法 SVG 與完整 data-* 屬性")
    void testMultiStationAndSpecialCharsSvg() throws Exception {
        Stop s1 = new Stop("s1", "§a中央 & <總站> \"A\" '1'", "world");
        s1.addGoldBlock(0, 64, 0);
        s1.setOwnerName("Avery <Admin>");
        s1.setPublicAccess(true);
        s1.setFareMode(FareMode.FREE);

        Stop s2 = new Stop("s2", "南港月台", "world");
        s2.addGoldBlock(200, 70, 120);
        s2.setOwnerName("Player & Co");
        s2.setPublicAccess(false);
        s2.setFareMode(FareMode.FLAT);
        s2.setFlatFare(15.5);

        Stop s3 = new Stop("s3", "板橋站", "world");
        s3.addGoldBlock(-120, 62, 180);
        s3.setPublicAccess(true);
        s3.setFareMode(FareMode.PER_BLOCK);
        s3.setFarePerBlock(0.25);

        Line redLine = new Line("line_red", "§c紅線 & Express");
        redLine.setColor("#ef4444");
        redLine.setStopIds(List.of("s1", "s2"));

        Line blueLine = new Line("line_blue", "藍線 <Main>");
        blueLine.setColor("§9");
        blueLine.setCircular(true);
        blueLine.setStopIds(List.of("s1", "s2", "s3"));

        List<RoutePoint> curvePoints = List.of(
                new RoutePoint("world", 0.5, 65.0, 0.5),
                new RoutePoint("world", 80.0, 66.0, 20.0),
                new RoutePoint("world", 150.0, 68.0, 75.0),
                new RoutePoint("world", 200.5, 71.0, 120.5)
        );
        SvgMapGenerator.RouteLookup lookup = (from, to) ->
                ("s1".equals(from) && "s2".equals(to)) ? curvePoints : null;

        SvgMapGenerator generator = new SvgMapGenerator();
        String svg = generator.generateSvg(List.of(s1, s2, s3), List.of(redLine, blueLine), lookup, "Test <Map> & Co");

        Document doc = parseXml(svg);
        Element root = doc.getDocumentElement();
        assertEquals("svg", root.getTagName());
        assertTrue(svg.contains("paint-order: stroke; stroke: #0f172a; stroke-width: 4px;"));
        assertTrue(svg.contains("&amp;"));
        assertTrue(svg.contains("&lt;總站&gt;"));

        // 驗證所有站點節點與 data-* 屬性
        NodeList groups = doc.getElementsByTagName("g");
        Map<String, Element> stationById = new HashMap<>();
        for (int i = 0; i < groups.getLength(); i++) {
            Element g = (Element) groups.item(i);
            if ("station".equals(g.getAttribute("class"))) {
                stationById.put(g.getAttribute("data-id"), g);
            }
        }

        assertEquals(3, stationById.size());

        Element g1 = stationById.get("s1");
        assertNotNull(g1);
        assertEquals("中央 & <總站> \"A\" '1'", g1.getAttribute("data-name"));
        assertEquals("world", g1.getAttribute("data-world"));
        assertEquals("1, 65, 1", g1.getAttribute("data-coords"));
        assertEquals("Avery <Admin>", g1.getAttribute("data-owner"));
        assertEquals("true", g1.getAttribute("data-public"));
        assertEquals("免費", g1.getAttribute("data-fare"));
        assertTrue(g1.getAttribute("data-lines").contains("紅線 & Express"));
        assertTrue(g1.getAttribute("data-lines").contains("藍線 <Main>"));

        Element g2 = stationById.get("s2");
        assertNotNull(g2);
        assertEquals("false", g2.getAttribute("data-public"));
        assertEquals("固定票價 $15.50", g2.getAttribute("data-fare"));
        // 轉乘站（s2 同時屬於紅線與藍線）+ 私人徽章 + 收費徽章，應有多個 circle
        assertTrue(g2.getElementsByTagName("circle").getLength() >= 4);

        Element g3 = stationById.get("s3");
        assertNotNull(g3);
        assertEquals("true", g3.getAttribute("data-public"));
        assertEquals("按距離計費 $0.25/格", g3.getAttribute("data-fare"));

        // 驗證同向共線平行偏移：兩條路線共有 s1-s2 區段，d 路徑不應完全重合
        NodeList paths = doc.getElementsByTagName("path");
        String redS1S2 = null;
        String blueS1S2 = null;
        for (int i = 0; i < paths.getLength(); i++) {
            Element p = (Element) paths.item(i);
            if (!"route-segment".equals(p.getAttribute("class"))) continue;
            if ("line_red".equals(p.getAttribute("data-line-id")) && redS1S2 == null) {
                redS1S2 = p.getAttribute("d");
            } else if ("line_blue".equals(p.getAttribute("data-line-id")) && blueS1S2 == null) {
                blueS1S2 = p.getAttribute("d");
            }
        }
        assertNotNull(redS1S2);
        assertNotNull(blueS1S2);
        assertNotEquals(redS1S2, blueS1S2);
    }

    private static Document parseXml(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }
}
