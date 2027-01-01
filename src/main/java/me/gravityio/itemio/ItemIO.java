package me.gravityio.itemio;

import com.mojang.blaze3d.platform.InputConstants;
import me.gravityio.itemio.helper.Helper;
import me.gravityio.itemio.helper.RenderHelper;
import me.gravityio.itemio.helper.ScreenHandlerHelper;
import me.gravityio.itemio.lib.keybind.KeybindManager;
import me.gravityio.itemio.lib.keybind.KeybindWrapper;
import me.gravityio.itemio.mixins.mod.GameModeAccessor;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.util.Util;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.world.entity.player.Input;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.client.ScrollWheelHandler;

import java.util.*;

public class ItemIO implements ClientModInitializer {
    public static final String MOD_ID = "itemio";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final SimpleParticleType STORE_PARTICLE = ParticleTypes.HAPPY_VILLAGER;
    private static final SimpleParticleType ADD_BLOCK_PARTICLE = ParticleTypes.GLOW;
    private static final SimpleParticleType REMOVE_BLOCK_PARTICLE = ParticleTypes.SMALL_FLAME;

    private static final String FAR_INVENTORY_KEY = "messages.itemio.far_inventory";
    private static final String TOGGLE_KEY = "messages.itemio.toggle";

    private static final KeybindWrapper STORE = Util.make(
            KeybindWrapper.of("key.itemio.store", InputConstants.KEY_V, KeyMapping.Category.register(getId("name"))),
            bind -> bind.setWorkInScreen(true)
    );

    private static final int INCREMENT_MODIFIER_KEY = InputConstants.KEY_LSHIFT;
    private static final int RESTOCK_MODIFIER_KEY = InputConstants.KEY_LCONTROL;

    private static final int TIMEOUT = 2000;

    public static boolean IS_DEV;
    public static ItemIO INSTANCE;

    private final Set<BlockRec> inventoryBlocks = new HashSet<>();
    private ItemStack heldStack = ItemStack.EMPTY;
    private BlockRec currentInventoryBlock;
    private Iterator<BlockRec> inventoryBlockIterator;
    private Iterator<Integer> splitSlotIndexIterator;

    private int slotIndex;
    private int splitCount;

    public boolean waiting;
    private boolean fromScreen;
    private boolean anyInvalid;
    private boolean isStoreDown;

    private long startWaiting;

    public static Identifier getId(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }

    /**
     * Whether is in a screen that should run inventory operations
     */
    public static boolean isValidScreen(Minecraft client) {
        return client.gui.screen() instanceof AbstractContainerScreen<?> && client.player.containerMenu == client.player.inventoryMenu;
    }

    public static boolean isKeyPressed(int keycode) {
        return InputConstants.isKeyDown(keycode);
    }

    // TODO: Compatibility: IRIS Mod Compatibility shaders

    public static void DEBUG(String message, Object... args) {
        if (!IS_DEV) {
            return;
        }

        LOGGER.info(message, args);
    }

    @Override
    public void onInitializeClient() {
        INSTANCE = this;

        IS_DEV = FabricLoader.getInstance().isDevelopmentEnvironment();
        KeybindManager.init();

        ModConfig.HANDLER.load();
        ModConfig.INSTANCE = ModConfig.HANDLER.instance();

        var client = Minecraft.getInstance();
        ClientTickEvents.START_LEVEL_TICK.register(w -> {
            KeybindManager.tick(client);
        });
        ClientTickEvents.END_LEVEL_TICK.register(w -> {
            if (!ModConfig.INSTANCE.enable_mod) return;
            this.onTick(client);
        });
        ModEvents.ON_SCREEN_FULLY_OPENED.register(handler -> {
            if (!ModConfig.INSTANCE.enable_mod || client.player == null || handler == client.player.inventoryMenu) return;
            this.onScreenFullyOpened(client, handler);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client1) -> {
            this.isStoreDown = false;
            this.clear();
        });

        STORE.onPressed(() -> {
            if (!ModConfig.INSTANCE.enable_mod) return;

            if (client.gui.screen() != null) {
                if (ModConfig.INSTANCE.inventory_operations && !this.isStoreDown && isValidScreen(client)) {
                    this.tickItemScreenIO(client);
                    return;
                }
                return;
            }

            if (ModConfig.INSTANCE.toggle_bind) {
                this.toggleStoreDown(client);
            } else {
                this.isStoreDown = true;
            }
        });

        STORE.onRelease(() -> {
            if (!ModConfig.INSTANCE.enable_mod) return;
            if (ModConfig.INSTANCE.toggle_bind) return;

            this.isStoreDown = false;
            this.onReleaseIO(client);
        });

        ModEvents.ON_KEY.register((action, event) -> {
            if (!ModConfig.INSTANCE.enable_mod) return false;
            if (client.player == null || !this.isStoreDown || action != InputConstants.PRESS || event.key() != InputConstants.KEY_ESCAPE) return false;

            client.player.sendOverlayMessage(Component.translatable("messages.itemio.cancel").withColor(0xFF5555));
            this.isStoreDown = false;
            this.clear();
            return true;
        });
        RenderHelper.register(client, this::getSelection);
    }

    private void toggleStoreDown(Minecraft client) {
        if (!this.isStoreDown) {
            client.player.sendOverlayMessage(Component.translatable(TOGGLE_KEY));
        }
        this.isStoreDown = !this.isStoreDown;
        if (!this.isStoreDown) {
            this.onReleaseIO(client);
        }
    }

    private RenderHelper.Selection getSelection(Minecraft client) {
        if (!ModConfig.INSTANCE.enable_mod || this.inventoryBlocks.isEmpty() || client.player == null || this.waiting) {
            return null;
        }
        if (ModConfig.INSTANCE.need_look_at_container && Helper.getLookingAtInventory(client) == null) {
            return null;
        }

        ItemStack item = this.fromScreen ? client.player.getInventory().getItem(this.slotIndex) : client.player.getMainHandItem();
        return new RenderHelper.Selection(this.inventoryBlocks, item);
    }

    private void onTick(Minecraft client) {
        if (this.isStoreDown) {
            this.tickItemIO(client);
        }
        if (this.waiting) {
            this.tickWaiting();
        }
    }

    private void tickWaiting() {
        if ((System.currentTimeMillis() - this.startWaiting) > TIMEOUT) {
            this.clear();
        }
    }

    private void tickItemScreenIO(Minecraft client) {
        var slot = Helper.getHoveredSlot(client);
        if (slot == null) return;
        if (slot.getContainerSlot() >= client.player.getInventory().getNonEquipmentItems().size()) return;
        if (slot.container != client.player.getInventory()) return;

        DEBUG("Ticking ItemScreenIO, slot {}", slot.getContainerSlot());
        if (ModConfig.INSTANCE.toggle_bind) {
            this.toggleStoreDown(client);
        } else {
            this.isStoreDown = true;
        }
        this.fromScreen = true;
        this.slotIndex = slot.getContainerSlot();
        client.player.closeContainer();
    }

    private void tickItemIO(Minecraft client) {
        var hit = Helper.getLookingAtInventory(client);

        if (this.getInvalidBlocks(client.level, client.player).isEmpty()) {
            this.anyInvalid = false;
        } else {
            if (!this.anyInvalid) {
                client.player.sendOverlayMessage(Component.translatable(FAR_INVENTORY_KEY));
                this.anyInvalid = true;
            }
        }

        if (this.waiting || hit == null) {
            return;
        }

        var blockRec = BlockRec.of(client.level, client.player, hit.getBlockPos(), hit.getDirection());
        if (this.inventoryBlocks.contains(blockRec)) return;
        DEBUG("Adding '{}'", hit.getBlockPos().toShortString());
        var pos = blockRec.getParticlePosition();
        client.level.addParticle(ADD_BLOCK_PARTICLE, pos.x, pos.y, pos.z, 0, 0, 0);
        this.inventoryBlocks.add(blockRec);
        client.player.playSound(SoundEvents.ITEM_PICKUP, 1, client.level.getRandom().nextFloat() + 0.5f);
    }

    private void onReleaseIO(Minecraft client) {
        if (this.waiting || this.inventoryBlocks.isEmpty()) {
            return;
        }

        if (ModConfig.INSTANCE.need_look_at_container) {
            BlockHitResult hit = Helper.getLookingAtInventory(client);
            if (hit == null) {
                this.clear();
                return;
            }
        }

        this.startWaiting = System.currentTimeMillis();
        this.removeInvalid(client.level, client.player);
        if (this.inventoryBlocks.isEmpty()) {
            this.clear();
            return;
        }
        if (!this.fromScreen) {
            this.heldStack = client.player.getMainHandItem().copy();
            this.slotIndex = client.player.getInventory().getSelectedSlot();
        } else {
            this.heldStack = client.player.getInventory().getItem(this.slotIndex).copy();
        }
        this.inventoryBlockIterator = this.inventoryBlocks.iterator();
        this.waiting = true;
        this.splitCount = (int) Math.floor((double) this.heldStack.getCount() / this.inventoryBlocks.size());

        DEBUG("Item: '{}', Count: '{}', Inventories: '{}', Split: '{}'", this.heldStack, this.heldStack.getCount(), this.inventoryBlocks.size(), this.splitCount);

        if (this.nextInventoryBlock()) {
            this.sendOpenScreenPacket(client, this.currentInventoryBlock);
        } else {
            this.clear();
        }
    }

    private void clear() {
        this.heldStack = null;
        this.currentInventoryBlock = null;
        this.inventoryBlocks.clear();
        this.inventoryBlockIterator = null;
        this.splitSlotIndexIterator = null;

        this.fromScreen = false;
        this.waiting = false;
    }

    private boolean nextInventoryBlock() {
        if (!this.inventoryBlockIterator.hasNext()) return false;
        this.currentInventoryBlock = this.inventoryBlockIterator.next();
        return true;
    }

    private void sendOpenScreenPacket(Minecraft client, BlockRec rec) {
        if (client.getConnection() == null || client.gameMode == null) return;
        DEBUG("Sending open screen packet for '{}'", rec.pos().toShortString());
        var gameMode = (GameModeAccessor) client.gameMode;
        gameMode.itemio$syncSelectedSlot();

        // The server bypasses container interaction while the player is sneaking with an item.
        Input input = client.player.getLastSentInput();
        if (input.shift()) {
            client.getConnection().send(new ServerboundPlayerInputPacket(new Input(
                    input.forward(), input.backward(), input.left(), input.right(), input.jump(), false, input.sprint())));
        }
        gameMode.itemio$sendInteraction(client.level,
                sequence -> new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, rec.toBlockHitResult(), sequence));
        if (input.shift()) {
            client.getConnection().send(new ServerboundPlayerInputPacket(input));
        }
    }

    private void onScreenFullyOpened(Minecraft client, AbstractContainerMenu handler) {
        if (!this.waiting) return;

        if (this.splitSlotIndexIterator == null && !this.heldStack.isEmpty()) {
            int slotId = ScreenHandlerHelper.findIndexSlotID(this.slotIndex, client.player.containerMenu, ScreenHandlerHelper.InventoryType.PLAYER);
            Slot[] slots = ScreenHandlerHelper.splitStackQuickCraft(client.gameMode, client.player, slotId, splitCount);
            if (slots != null) {
                StringBuilder sb = new StringBuilder(20);
                for (Slot slot : slots) {
                    sb.append(slot.getContainerSlot()).append(", ");
                }
                DEBUG("Splitting stacks: {}", sb.toString());
                this.splitSlotIndexIterator = Arrays.stream(slots).mapToInt(Slot::getContainerSlot).iterator();
            }
        }

        DEBUG("Screen {} fully opened.", handler);
        var slotId = ScreenHandlerHelper.findIndexSlotID(this.slotIndex, handler, ScreenHandlerHelper.InventoryType.PLAYER);
        var outputSlotId = ScreenHandlerHelper.getFullOutputSlotID(handler, ScreenHandlerHelper.InventoryType.OTHER);
        if (outputSlotId != -1 && (this.heldStack.isEmpty() || Helper.isExactlyTheSame(handler.getSlot(outputSlotId).getItem(), this.heldStack))) {
            DEBUG("Moving items found in the output slot into our selected slot.");
            ScreenHandlerHelper.moveToOrShift(client, outputSlotId, slotId);
        } else {
            if (this.heldStack.isEmpty()) {
                DEBUG("Moving first found stack to our selected slot.");
                int nonEmptySlotID = ScreenHandlerHelper.getNonEmptySlotID(handler, ScreenHandlerHelper.InventoryType.OTHER, false);
                if (nonEmptySlotID != -1) {
                    ScreenHandlerHelper.moveToOrShift(client, nonEmptySlotID, slotId);
                }
            } else {
                if (this.splitSlotIndexIterator != null) {
                    int splitSlotIndex = this.splitSlotIndexIterator.next();
                    var splitSlotId = ScreenHandlerHelper.findIndexSlotID(splitSlotIndex, handler, ScreenHandlerHelper.InventoryType.PLAYER);
                    DEBUG("Quick moving stack we split before at slot index {} and slot id {}.", splitSlotIndex, splitSlotId);
                    Helper.shiftClickSlot(client.gameMode, client.player, splitSlotId);
                } else {
                    DEBUG("Quick moving stack by splitting iteratively.");
                    ScreenHandlerHelper.splitStackShift(client.gameMode, client.player, slotId, this.splitCount);
                }
            }
        }

        client.player.closeContainer();

        var pos = this.currentInventoryBlock.getParticlePosition();
        client.level.addParticle(STORE_PARTICLE, pos.x, pos.y, pos.z, 0, 0, 0);
        if (!this.nextInventoryBlock()) {
            DEBUG("All screens have been processed.");
            if (!ItemStack.matches(this.heldStack, client.player.getMainHandItem())) {
                client.player.playSound(SoundEvents.ITEM_PICKUP, 1, 1);
            }

            if (this.doScroll()) {
                DEBUG("Scrolling hotbar");
                var inv =client.player.getInventory();
                var index = ScrollWheelHandler.getNextScrollWheelSelection(-1, inv.getSelectedSlot(), Inventory.getSelectionSize());
                inv.setSelectedSlot(index);
            }

            if (this.doRestock() && client.player.getMainHandItem().isEmpty()) {
                int foundSlotId = ScreenHandlerHelper.findSlotID(this.heldStack, client.player.containerMenu, ScreenHandlerHelper.InventoryType.PLAYER, Helper::isExactlyTheSame);
                DEBUG("Restocking item {} found at {}", this.heldStack, foundSlotId);
                if (foundSlotId != -1) {
                    Helper.swapSlot(client.gameMode, client.player, foundSlotId, this.slotIndex);
                }
            }
            this.clear();
        } else {
            this.sendOpenScreenPacket(client, this.currentInventoryBlock);
        }
    }

    /**
     * Returns a list of blocks that are 'invalid', meaning they are too far away from the player.
     */
    private List<BlockRec> getInvalidBlocks(Level world, Player player) {
        List<BlockRec> invalid = new ArrayList<>();
        for (BlockRec blockRec : this.inventoryBlocks) {
            BlockPos pos = blockRec.pos();
            BlockEntity blockEntity = world.getBlockEntity(pos);
            if (!blockRec.isTooFar(player) && blockEntity instanceof Container) continue;
            invalid.add(blockRec);
        }
        return invalid;
    }

    /**
     * Removes all blocks that are too far away from the player.
     */
    private void removeInvalid(Level world, Player player) {
        var hadSomeTooFar = false;
        for (BlockRec blockRec : this.getInvalidBlocks(world, player)) {
            this.inventoryBlocks.remove(blockRec);
            Vec3 particlePos = blockRec.getParticlePosition();
            player.level().addParticle(REMOVE_BLOCK_PARTICLE, particlePos.x, particlePos.y, particlePos.z, 0, 0, 0);
            DEBUG("Removing '{}'", blockRec.pos().toShortString());
            hadSomeTooFar = true;
        }
        if (hadSomeTooFar) {
            player.sendOverlayMessage(Component.translatable(FAR_INVENTORY_KEY));
        }
    }

    private boolean doRestock() {
        return isKeyPressed(RESTOCK_MODIFIER_KEY);
    }

    private boolean doScroll() {
        return isKeyPressed(INCREMENT_MODIFIER_KEY);
    }

}
