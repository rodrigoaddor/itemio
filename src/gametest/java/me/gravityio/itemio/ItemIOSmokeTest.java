package me.gravityio.itemio;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import org.spongepowered.asm.mixin.MixinEnvironment;

@SuppressWarnings("UnstableApiUsage")
public class ItemIOSmokeTest implements FabricClientGameTest {
    private static final BlockPos FIRST = new BlockPos(0, 101, 2);
    private static final BlockPos SECOND = new BlockPos(2, 101, 0);

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            var input = context.getInput();
            world.getConnection().waitForChunksRender();
            server.runCommand("fill -4 99 -4 4 99 4 minecraft:stone");
            server.runCommand("setblock 0 101 2 minecraft:chest");
            server.runCommand("setblock 2 101 0 minecraft:chest");
            server.runCommand("tp @p 0.5 100 0.5");
            server.runCommand("item replace entity @p hotbar.0 with minecraft:diamond 12");
            context.waitTicks(12);

            input.lookAt(FIRST);
            input.holdKey(InputConstants.KEY_V);
            context.waitTicks(5);
            input.lookAt(SECOND);
            context.waitTicks(5);
            context.takeScreenshot("itemio-selection");
            input.releaseKey(InputConstants.KEY_V);
            context.waitFor(client -> client.player.getMainHandItem().isEmpty() && !ItemIO.INSTANCE.waiting, 60);
            assertCount(world, FIRST, 6);
            assertCount(world, SECOND, 6);

            input.lookAt(FIRST);
            input.holdKeyFor(InputConstants.KEY_V, 5);
            context.waitFor(client -> client.player.getMainHandItem().is(Items.DIAMOND) && !ItemIO.INSTANCE.waiting, 60);
            assertCount(world, FIRST, 0);

            input.lookAt(SECOND);
            input.holdKey(InputConstants.KEY_V);
            context.waitTicks(5);
            input.pressKey(InputConstants.KEY_ESCAPE);
            input.releaseKey(InputConstants.KEY_V);
            context.waitTicks(8);
            assertCount(world, SECOND, 6);

            input.lookAt(FIRST);
            input.holdShift();
            input.holdKeyFor(InputConstants.KEY_V, 5);
            context.waitFor(client -> client.player.getInventory().getSelectedSlot() == 1, 60);
            input.releaseShift();
            assertCount(world, FIRST, 6);

            MixinEnvironment.getCurrentEnvironment().audit();
        }
    }

    private void assertCount(TestSingleplayerContext world, BlockPos pos, int expected) {
        world.getConnection().waitForServerboundPackets();
        int actual = world.getServer().computeOnServer(server ->
                ((ChestBlockEntity) world.getConnection().getServerLevel().getBlockEntity(pos)).countItem(Items.DIAMOND));
        if (actual != expected) throw new AssertionError("Chest " + pos + ": expected " + expected + ", got " + actual);
    }
}
