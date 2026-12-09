package com.avery.atrain.cinematic;

import com.avery.atrain.model.Stop;
import com.avery.atrain.model.TravelDirection;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 驗證去／回程區間行駛秒數解析，確保回程對稱套用同一區間設定而不誤讀下一段秒數。
 */
public class SegmentTravelSecondsTest {

    private static Stop makeStop(String id, String lineId, int travelSeconds) {
        Stop stop = new Stop();
        stop.setId(id);
        if (travelSeconds > 0) {
            stop.setTravelSecondsToNext(lineId, travelSeconds);
        }
        return stop;
    }

    @Test
    @DisplayName("去程時應讀取起點站設定的行駛秒數")
    void forwardUsesCurrentStopSeconds() {
        String lineId = "main";
        Stop silverBirch = makeStop("silver_birch", lineId, 43);
        Stop skyCity = makeStop("sky_city", lineId, 30);

        int sec = CinematicTransitTask.resolveSegmentTravelSeconds(
                silverBirch, skyCity, lineId, TravelDirection.FORWARD, 25);

        assertEquals(43, sec);
    }

    @Test
    @DisplayName("回程時應對稱讀取目標站（去程起點）的秒數，不可誤讀出發站往下一段的秒數")
    void reverseUsesTargetStopSecondsInsteadOfCurrentStopNextSegment() {
        String lineId = "main";
        // 模擬：#5 銀樺澤 -> 天空之城 (43秒)，#6 天空之城 -> 礦山車站 (30秒)
        Stop silverBirch = makeStop("silver_birch", lineId, 43);
        Stop skyCity = makeStop("sky_city", lineId, 30);
        Stop mineStation = makeStop("mine_station", lineId, 0);

        // 回程：天空之城 -> 銀樺澤，應套用 43 秒而非 30 秒
        int secSkyToSilver = CinematicTransitTask.resolveSegmentTravelSeconds(
                skyCity, silverBirch, lineId, TravelDirection.REVERSE, 25);
        assertEquals(43, secSkyToSilver);

        // 回程：礦山車站 -> 天空之城，應套用 30 秒
        int secMineToSky = CinematicTransitTask.resolveSegmentTravelSeconds(
                mineStation, skyCity, lineId, TravelDirection.REVERSE, 25);
        assertEquals(30, secMineToSky);
    }

    @Test
    @DisplayName("當對應去程起點站未設定秒數時，應回退使用預設秒數")
    void fallsBackToDefaultWhenUnset() {
        String lineId = "main";
        Stop a = makeStop("a", lineId, 0);
        Stop b = makeStop("b", lineId, 30);

        assertEquals(25, CinematicTransitTask.resolveSegmentTravelSeconds(
                a, b, lineId, TravelDirection.FORWARD, 25));
        assertEquals(25, CinematicTransitTask.resolveSegmentTravelSeconds(
                b, a, lineId, TravelDirection.REVERSE, 25));
    }
}
