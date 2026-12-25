package com.replaypov;

import com.mojang.blaze3d.platform.InputConstants;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.context.PacketContext;
import net.fabricmc.fabric.api.networking.v1.context.PacketContextProvider;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.Holder;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public class ReplayPovClient implements ClientModInitializer {

    public static final Logger LOGGER = LoggerFactory.getLogger("replay-pov");

    private static final class PlayerHudState {
        final Map<String, byte[]> statefulPackets = new LinkedHashMap<>();
        final Map<String, byte[]> screenPackets = new LinkedHashMap<>();
        final Map<UUID, Map<Integer, byte[]>> bossBars = new LinkedHashMap<>();
    }

    private static ReplayPovClient INSTANCE;
    private static final Map<String, Long> LOCKED_CLOCK_OFFSETS = new HashMap<>();

    private ReplayPovConfig config;
    private KeyMapping toggleScreensKey;

    private final Map<UUID, PlayerHudState> playerStates = new HashMap<>();
    private final Map<Integer, UUID> eidToUuid = new HashMap<>();
    private final Set<UUID> currentlyShownBossBars = new HashSet<>();
    private final Map<String, Long> seenPlayerChats = new HashMap<>();
    private long lastChatGcMs = 0L;

    private UUID currentSpectatedUuid = null;
    private boolean routedScreenOpen = false;
    private ClientPacketListener cachedListener = null;
    private ProtocolInfo<ClientGamePacketListener> cachedProtocol = null;
    private boolean isDispatching = false;

    @Override
    public void onInitializeClient() {
        INSTANCE = this;
        config = ReplayPovConfig.load();

        toggleScreensKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.replaypov.toggle_screens",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_K,
                KeyMapping.Category.SPECTATOR
        ));

        registerRoutedChannel(RoutedHudPayload.TYPE);
        registerRoutedChannel(RoutedHudPayload.LEGACY_TYPE);

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> resetState(client));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> resetState(client));
        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);

        LOGGER.info("[ReplayPOV] Initialized multi-POV replay client router");
    }

    private void registerRoutedChannel(RoutedHudPayload.Type<RoutedHudPayload> type) {
        PayloadTypeRegistry.clientboundPlay().register(type, RoutedHudPayload.codecFor(type));
        ClientPlayNetworking.registerGlobalReceiver(type, (payload, context) ->
                context.client().execute(() -> onRoutedPacket(context.client(), payload)));
    }

    public static boolean isInReplayMod(Minecraft mc) {
        return mc != null
                && mc.player != null
                && "com.replaymod.replay.camera.CameraEntity".equals(mc.player.getClass().getName());
    }

    public static boolean isKnownRoutedPlayerEid(int eid) {
        return INSTANCE != null && INSTANCE.eidToUuid.containsKey(eid);
    }

    public static boolean isDispatchingRouted() {
        return INSTANCE != null && INSTANCE.isDispatching;
    }

    public static boolean shouldAcceptClockUpdate(Holder<WorldClock> clock, long gameTime, long totalTicks) {
        String key = clock.getRegisteredName();
        long offset = totalTicks - gameTime;
        Long locked = LOCKED_CLOCK_OFFSETS.get(key);
        if (locked == null) {
            LOCKED_CLOCK_OFFSETS.put(key, offset);
            return true;
        }
        return Math.abs(offset - locked) <= 100L;
    }

    public static boolean shouldShowPlayerChat(UUID sender, int index, long timestampMs, String content) {
        if (INSTANCE == null) {
            return true;
        }
        long now = System.currentTimeMillis();
        if (now - INSTANCE.lastChatGcMs > 10000L) {
            INSTANCE.seenPlayerChats.entrySet().removeIf(e -> now - e.getValue() > 15000L);
            INSTANCE.lastChatGcMs = now;
        }
        String key = sender + "|" + index + "|" + timestampMs + "|" + content;
        Long prev = INSTANCE.seenPlayerChats.get(key);
        if (prev != null && (now - prev) < 10000L) {
            return false;
        }
        INSTANCE.seenPlayerChats.put(key, now);
        return true;
    }

    private void clearExternalHuds() {
        if (config == null || config.externalHudClearHooks == null) {
            return;
        }
        for (ReplayPovConfig.ClearHook hook : config.externalHudClearHooks) {
            if (hook == null || hook.className == null || hook.className.isBlank()) {
                continue;
            }
            try {
                Class<?> cls = Class.forName(hook.className);
                Object target = null;
                if (hook.instanceField != null && !hook.instanceField.isBlank()) {
                    target = cls.getField(hook.instanceField).get(null);
                }
                cls.getMethod(hook.clearMethod).invoke(target);
            } catch (Throwable ignored) {
            }
        }
    }

    private void closeRoutedScreenIfOpen(Minecraft client) {
        if (!routedScreenOpen || client == null) {
            return;
        }
        routedScreenOpen = false;
        try {
            if (client.player != null) {
                client.player.clientSideCloseContainer();
            }
            if (client.gui.screen() != null) {
                client.gui.setScreen(null);
            }
        } catch (Throwable ignored) {
        }
    }

    private void resetState(Minecraft client) {
        closeRoutedScreenIfOpen(client);
        playerStates.clear();
        eidToUuid.clear();
        currentlyShownBossBars.clear();
        seenPlayerChats.clear();
        LOCKED_CLOCK_OFFSETS.clear();
        currentSpectatedUuid = null;
        cachedListener = null;
        cachedProtocol = null;
        clearExternalHuds();
    }

    private void onRoutedPacket(Minecraft client, RoutedHudPayload payload) {
        UUID srcUuid = payload.sourceUuid();
        if (payload.sourceEntityId() != 0) {
            eidToUuid.put(payload.sourceEntityId(), srcUuid);
        }

        PlayerHudState state = playerStates.computeIfAbsent(srcUuid, k -> new PlayerHudState());

        if (payload.isScreen()) {
            updateScreenCache(state, payload);
        } else if (payload.isStateful()) {
            String key = payload.stateKey();
            if ("v:inv".equals(key)) {
                state.statefulPackets.keySet().removeIf(k -> k.startsWith("v:slot:") || k.startsWith("v:pinv:"));
            }
            state.statefulPackets.put(key, payload.innerPacketBytes());
        } else if (payload.isBossEvent()) {
            updateBossBarCache(state, payload.innerPacketBytes());
        }

        UUID activeUuid = resolveActiveSpectatedUuid(client);
        if (!Objects.equals(activeUuid, currentSpectatedUuid)) {
            switchSpectatedPlayer(client, activeUuid);
            if (Objects.equals(srcUuid, currentSpectatedUuid) && (payload.isStateful() || payload.isBossEvent() || payload.isScreen())) {
                return;
            }
        }

        if (Objects.equals(srcUuid, currentSpectatedUuid)) {
            if (payload.isScreen()) {
                handleLiveScreenPacket(client, payload);
                return;
            }
            if (payload.isBossEvent() && !trackAndShouldDispatchBossBar(payload.innerPacketBytes())) {
                return;
            }
            dispatchRawPacket(client, payload.innerPacketBytes());
        }
    }

    private static void updateScreenCache(PlayerHudState state, RoutedHudPayload payload) {
        if (!payload.isStateful()) {
            return;
        }
        String key = payload.stateKey();
        if ("scr:close".equals(key)) {
            state.screenPackets.keySet().removeIf(k -> !k.startsWith("scr:dlg_"));
        } else if ("scr:dlg_close".equals(key)) {
            state.screenPackets.keySet().removeIf(k -> k.startsWith("scr:dlg_"));
        } else if ("scr:open".equals(key)) {
            state.screenPackets.keySet().removeIf(k -> !k.startsWith("scr:dlg_"));
            state.screenPackets.put(key, payload.innerPacketBytes());
        } else if ("scr:content".equals(key)) {
            state.screenPackets.keySet().removeIf(k -> k.startsWith("scr:slot:"));
            state.screenPackets.put(key, payload.innerPacketBytes());
        } else if ("scr:dlg_open".equals(key)) {
            state.screenPackets.keySet().removeIf(k -> k.startsWith("scr:dlg_"));
            state.screenPackets.put(key, payload.innerPacketBytes());
        } else {
            state.screenPackets.put(key, payload.innerPacketBytes());
        }
    }

    private void handleLiveScreenPacket(Minecraft client, RoutedHudPayload payload) {
        if (!config.showSpectatedScreens) {
            return;
        }
        String key = payload.stateKey();
        if ("scr:close".equals(key) || "scr:dlg_close".equals(key)) {
            if (routedScreenOpen) {
                dispatchRawPacket(client, payload.innerPacketBytes());
                if (client.gui.screen() == null) {
                    routedScreenOpen = false;
                }
            }
            return;
        }
        // Never hijack the user's own Pause/Settings/ReplayMod menu screen
        if (client.gui.screen() != null && !routedScreenOpen) {
            return;
        }
        // Only apply container updates if we actually have a routed screen open or this packet opens one
        boolean isOpener = "scr:open".equals(key) || "scr:dlg_open".equals(key) || !payload.isStateful();
        if (!isOpener && !routedScreenOpen) {
            return;
        }
        dispatchRawPacket(client, payload.innerPacketBytes());
        if (client.gui.screen() != null) {
            routedScreenOpen = true;
        }
    }

    private void replayCachedScreen(Minecraft client, PlayerHudState state) {
        if (!config.showSpectatedScreens || state.screenPackets.isEmpty()) {
            return;
        }
        if (client.gui.screen() != null && !routedScreenOpen) {
            return;
        }
        byte[] openPkt = state.screenPackets.get("scr:open");
        if (openPkt != null) {
            dispatchRawPacket(client, openPkt);
            byte[] contentPkt = state.screenPackets.get("scr:content");
            if (contentPkt != null) {
                dispatchRawPacket(client, contentPkt);
            }
            for (Map.Entry<String, byte[]> e : state.screenPackets.entrySet()) {
                if (e.getKey().startsWith("scr:slot:")) {
                    dispatchRawPacket(client, e.getValue());
                }
            }
            byte[] merchantPkt = state.screenPackets.get("scr:merchant");
            if (merchantPkt != null) {
                dispatchRawPacket(client, merchantPkt);
            }
            if (client.gui.screen() != null) {
                routedScreenOpen = true;
            }
            return;
        }
        byte[] dlgOpen = state.screenPackets.get("scr:dlg_open");
        if (dlgOpen != null) {
            dispatchRawPacket(client, dlgOpen);
            byte[] dlgHud = state.screenPackets.get("scr:dlg_hud");
            if (dlgHud != null) {
                dispatchRawPacket(client, dlgHud);
            }
            if (client.gui.screen() != null) {
                routedScreenOpen = true;
            }
        }
    }

    private void onClientTick(Minecraft client) {
        if (routedScreenOpen && client.gui.screen() == null) {
            routedScreenOpen = false;
        }
        while (toggleScreensKey != null && toggleScreensKey.consumeClick()) {
            config.showSpectatedScreens = !config.showSpectatedScreens;
            config.save();
            if (!config.showSpectatedScreens) {
                closeRoutedScreenIfOpen(client);
            } else if (currentSpectatedUuid != null) {
                PlayerHudState state = playerStates.get(currentSpectatedUuid);
                if (state != null) {
                    replayCachedScreen(client, state);
                }
            }
            if (isInReplayMod(client)) {
                client.gui.chatListener().handleOverlay(Component.literal(
                        "[ReplayPOV] Spectated Screens: " + (config.showSpectatedScreens ? "ON" : "OFF")
                ));
            }
        }

        if (client.level == null || client.getConnection() == null) {
            return;
        }
        UUID activeUuid = resolveActiveSpectatedUuid(client);
        if (!Objects.equals(activeUuid, currentSpectatedUuid)) {
            switchSpectatedPlayer(client, activeUuid);
        }
    }

    private UUID resolveActiveSpectatedUuid(Minecraft client) {
        Entity cam = client.getCameraEntity();
        if (cam == null) {
            return null;
        }
        UUID camUuid = cam.getUUID();
        if (playerStates.containsKey(camUuid)) {
            return camUuid;
        }
        UUID byEid = eidToUuid.get(cam.getId());
        if (byEid != null && playerStates.containsKey(byEid)) {
            return byEid;
        }
        return null;
    }

    private void switchSpectatedPlayer(Minecraft client, UUID newUuid) {
        ClientPacketListener listener = client.getConnection();
        closeRoutedScreenIfOpen(client);
        clearExternalHuds();

        try {
            client.getSoundManager().stop(null, SoundSource.RECORDS);
            client.getSoundManager().stop(null, SoundSource.MUSIC);
        } catch (Throwable ignored) {
        }

        if (listener != null && !currentlyShownBossBars.isEmpty()) {
            for (UUID bossUuid : currentlyShownBossBars) {
                try {
                    ClientboundBossEventPacket.createRemovePacket(bossUuid).handle(listener);
                } catch (Throwable ignored) {
                }
            }
            currentlyShownBossBars.clear();
        }

        currentSpectatedUuid = newUuid;
        if (newUuid == null || listener == null) {
            return;
        }

        PlayerHudState state = playerStates.get(newUuid);
        if (state == null) {
            return;
        }

        byte[] invPkt = state.statefulPackets.get("v:inv");
        if (invPkt != null) {
            dispatchRawPacket(client, invPkt);
        }
        for (Map.Entry<String, byte[]> e : state.statefulPackets.entrySet()) {
            String k = e.getKey();
            if (k.startsWith("v:slot:") || k.startsWith("v:pinv:")) {
                dispatchRawPacket(client, e.getValue());
            }
        }
        for (Map.Entry<String, byte[]> e : state.statefulPackets.entrySet()) {
            String k = e.getKey();
            if (!"v:inv".equals(k) && !k.startsWith("v:slot:") && !k.startsWith("v:pinv:")) {
                dispatchRawPacket(client, e.getValue());
            }
        }
        for (Map.Entry<UUID, Map<Integer, byte[]>> be : state.bossBars.entrySet()) {
            for (byte[] raw : be.getValue().values()) {
                dispatchRawPacket(client, raw);
            }
            currentlyShownBossBars.add(be.getKey());
        }
        replayCachedScreen(client, state);
    }

    private void dispatchRawPacket(Minecraft client, byte[] rawBytes) {
        if (isDispatching) {
            return;
        }
        ClientPacketListener listener = client.getConnection();
        if (listener == null) {
            return;
        }
        ProtocolInfo<ClientGamePacketListener> protocol = getOrCreateProtocol(listener);
        if (protocol == null) {
            return;
        }
        isDispatching = true;
        ByteBuf rawBuf = Unpooled.wrappedBuffer(rawBytes);
        try {
            Runnable decodeAndHandle = () -> {
                Packet<? super ClientGamePacketListener> packet = protocol.codec().decode(rawBuf);
                packet.handle(listener);
                syncLocalPlayerHudToCamera(client);
            };
            if (listener instanceof PacketContextProvider provider) {
                PacketContext.runWithContext(provider, decodeAndHandle);
            } else {
                decodeAndHandle.run();
            }
        } catch (Throwable t) {
            LOGGER.debug("[ReplayPOV] Failed to dispatch routed packet ({} bytes)", rawBytes.length, t);
        } finally {
            rawBuf.release();
            isDispatching = false;
        }
    }

    private static void syncLocalPlayerHudToCamera(Minecraft client) {
        if (client.player == null) {
            return;
        }
        Entity cam = client.getCameraEntity();
        if (cam instanceof Player camPlayer && camPlayer != client.player) {
            camPlayer.getInventory().replaceWith(client.player.getInventory());
            camPlayer.getInventory().setSelectedSlot(client.player.getInventory().getSelectedSlot());
            camPlayer.setHealth(client.player.getHealth());
            camPlayer.getFoodData().setFoodLevel(client.player.getFoodData().getFoodLevel());
            camPlayer.getFoodData().setSaturation(client.player.getFoodData().getSaturationLevel());
            camPlayer.experienceLevel = client.player.experienceLevel;
            camPlayer.experienceProgress = client.player.experienceProgress;
            camPlayer.totalExperience = client.player.totalExperience;
        }
    }

    private ProtocolInfo<ClientGamePacketListener> getOrCreateProtocol(ClientPacketListener listener) {
        if (cachedListener == listener && cachedProtocol != null) {
            return cachedProtocol;
        }
        try {
            cachedProtocol = GameProtocols.CLIENTBOUND_TEMPLATE.bind(
                    RegistryFriendlyByteBuf.decorator(listener.registryAccess())
            );
            cachedListener = listener;
            return cachedProtocol;
        } catch (Throwable t) {
            LOGGER.error("[ReplayPOV] Failed to bind clientbound Play protocol", t);
            return null;
        }
    }

    private static void updateBossBarCache(PlayerHudState state, byte[] raw) {
        try {
            int pos = skipVarInt(raw, 0);
            if (pos + 16 >= raw.length) {
                return;
            }
            UUID bossUuid = readUuid(raw, pos);
            pos += 16;
            int action = readVarInt(raw, pos);
            if (action == 0) {
                Map<Integer, byte[]> ops = new LinkedHashMap<>();
                ops.put(0, raw);
                state.bossBars.put(bossUuid, ops);
            } else if (action == 1) {
                state.bossBars.remove(bossUuid);
            } else {
                Map<Integer, byte[]> ops = state.bossBars.get(bossUuid);
                if (ops != null) {
                    ops.put(action, raw);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean trackAndShouldDispatchBossBar(byte[] raw) {
        try {
            int pos = skipVarInt(raw, 0);
            if (pos + 16 >= raw.length) {
                return false;
            }
            UUID bossUuid = readUuid(raw, pos);
            pos += 16;
            int action = readVarInt(raw, pos);
            if (action == 0) {
                currentlyShownBossBars.add(bossUuid);
                return true;
            } else if (action == 1) {
                return currentlyShownBossBars.remove(bossUuid);
            } else {
                return currentlyShownBossBars.contains(bossUuid);
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int skipVarInt(byte[] buf, int pos) {
        while ((buf[pos++] & 0x80) != 0) {
            // continue
        }
        return pos;
    }

    private static int readVarInt(byte[] buf, int pos) {
        int val = 0;
        int shift = 0;
        while (true) {
            byte b = buf[pos++];
            val |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return val;
            }
            shift += 7;
        }
    }

    private static UUID readUuid(byte[] buf, int pos) {
        long msb = 0;
        long lsb = 0;
        for (int i = 0; i < 8; i++) {
            msb = (msb << 8) | (buf[pos + i] & 0xFFL);
        }
        for (int i = 8; i < 16; i++) {
            lsb = (lsb << 8) | (buf[pos + i] & 0xFFL);
        }
        return new UUID(msb, lsb);
    }
}
