package com.avery.atrain.command;

import com.avery.atrain.model.Stop;
import com.avery.atrain.sign.SignDirectionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

public class TrainCommandSignImageTest {

    private static World stubWorld(String name) {
        final Block[] airRef = new Block[1];
        airRef[0] = (Block) Proxy.newProxyInstance(
                Block.class.getClassLoader(),
                new Class<?>[]{Block.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getType" -> Material.AIR;
                    case "getRelative" -> airRef[0];
                    default -> null;
                }
        );
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "getBlockAt" -> airRef[0];
                    case "isChunkLoaded" -> true;
                    default -> null;
                }
        );
    }

    @Test
    @DisplayName("ImageFrame 指令應包含 combined 參數")
    void testBuildImageFrameCommandIncludesCombined() {
        String cmd = TrainCommand.buildImageFrameCommand(
                "stop_7da05065",
                "return",
                "http://0.0.0.0:8765/sign/stop_7da05065.png?dir=return"
        );
        assertEquals(
                "/imageframe create stop_7da05065_return http://0.0.0.0:8765/sign/stop_7da05065.png?dir=return 3 2 combined",
                cmd
        );
    }

    @Test
    @DisplayName("應正確解析自動執行參數並組合刪除與取代指令")
    void testExecuteModeAndReplaceDeleteCommands() {
        assertEquals(TrainCommand.ImageExecuteMode.EXECUTE, TrainCommand.parseImageExecuteMode("true"));
        assertEquals(TrainCommand.ImageExecuteMode.NONE, TrainCommand.parseImageExecuteMode("false"));
        assertEquals(TrainCommand.ImageExecuteMode.REPLACE, TrainCommand.parseImageExecuteMode("replace"));
        assertNull(TrainCommand.parseImageExecuteMode("invalid"));

        assertEquals(
                "/imageframe delete stop_7da05065_forward",
                TrainCommand.buildImageFrameDeleteCommand("stop_7da05065_forward")
        );
        assertEquals(
                "/train sign image stop_7da05065 forward replace",
                TrainCommand.buildImageFrameReplaceCommand("stop_7da05065", "forward")
        );
    }

    @Test
    @DisplayName("未指定方向時應依玩家位置自動判斷去程或回程月台")
    void testResolveImageDirectionModeAutoPlatform() {
        World world = stubWorld("world");

        Stop stop = new Stop("stop_7da05065", "測試站", "world");
        stop.setGoldBlocks(List.of("0,64,0", "20,64,0"));
        stop.setReturnGoldBlocks(List.of("20,64,0"));

        // 站在去程金磚上
        Location onForward = new Location(world, 0.5, 65.0, 0.5);
        assertEquals(SignDirectionMode.FORWARD,
                TrainCommand.resolveImageDirectionMode(stop, SignDirectionMode.AUTO, onForward));

        // 站在回程金磚上
        Location onReturn = new Location(world, 20.5, 65.0, 0.5);
        assertEquals(SignDirectionMode.RETURN,
                TrainCommand.resolveImageDirectionMode(stop, SignDirectionMode.AUTO, onReturn));

        // 站在回程月台旁牆邊（未踩在金磚上，但較靠近回程金磚）
        Location nearReturn = new Location(world, 18.0, 65.0, 3.0);
        assertEquals(SignDirectionMode.RETURN,
                TrainCommand.resolveImageDirectionMode(stop, SignDirectionMode.AUTO, nearReturn));

        // 站在去程月台旁牆邊（未踩在金磚上，但較靠近去程金磚）
        Location nearForward = new Location(world, 2.0, 65.0, 3.0);
        assertEquals(SignDirectionMode.FORWARD,
                TrainCommand.resolveImageDirectionMode(stop, SignDirectionMode.AUTO, nearForward));

        // 明確指定方向時應覆蓋自動判斷
        assertEquals(SignDirectionMode.FORWARD,
                TrainCommand.resolveImageDirectionMode(stop, SignDirectionMode.FORWARD, onReturn));
        assertEquals(SignDirectionMode.RETURN,
                TrainCommand.resolveImageDirectionMode(stop, SignDirectionMode.RETURN, onForward));

        // Console 或無玩家座標時回退為去程
        assertEquals(SignDirectionMode.FORWARD,
                TrainCommand.resolveImageDirectionMode(stop, SignDirectionMode.AUTO, null));

        // 未設定回程金磚時一律回傳去程
        Stop singlePlatform = new Stop("single", "單月台站", "world");
        singlePlatform.setGoldBlocks(List.of("0,64,0"));
        assertEquals(SignDirectionMode.FORWARD,
                TrainCommand.resolveImageDirectionMode(singlePlatform, SignDirectionMode.AUTO, onReturn));
    }
}
