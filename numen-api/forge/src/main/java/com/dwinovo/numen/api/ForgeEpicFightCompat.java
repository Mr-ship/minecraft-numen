package com.dwinovo.numen.api;

import com.dwinovo.numen.api.entity.NumenPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Epic Fight 移动动画输入同步兼容层（零硬依赖，仅在装有 {@code epicfight} 时启用）。
 *
 * <h2>为什么 AI 同伴在 Epic Fight 下移动没有动作</h2>
 * Epic Fight 客户端的 {@code AbstractClientPlayerPatch.updateMotion} 不读实体位移差，而是检查
 * {@code isMoving()}（{@code |dx| > 0.01 || |dz| > 0.01}）与 {@code dz < 0}（倒退倒放）。
 * 真玩家的客户端每 tick 发 {@code CPUpdatePlayerInput}，服务端再经 {@code SPUpdatePlayerInput}
 * 广播给追踪客户端；服务端假玩家 {@link NumenPlayer} 没有客户端，导致客户端的 {@code dx/dz} 恒为 0，
 * 移动时始终卡在 {@code IDLE} 站桩滑步。
 *
 * <p>本兼容层在每刻末尾（实体物理步进后）把 {@link NumenPlayer} 的输入（优先 {@code zza/xxa}，
 * 无按键而存在实际水平位移时按朝向投影）写入服务端 {@code ServerPlayerPatch} 并经
 * {@code SPUpdatePlayerInput} 同步给所有追踪客户端；新进入视野的玩家也在 {@code StartTracking}
 * 时立即补发一次。
 */
final class ForgeEpicFightCompat {

    private static final String MOD_ID = "epicfight";
    private static final float INPUT_EPSILON = 0.01f;
    private static final double MOVE_EPSILON = 0.015;
    private static final int MOVING_KEEPALIVE_TICKS = 10;

    private static final Map<UUID, MotionState> STATES = new ConcurrentHashMap<>();
    private static volatile EpicFightBridge bridge;
    private static volatile boolean bridgeAttempted;
    private static volatile boolean syncErrorLogged;

    private ForgeEpicFightCompat() {}

    static void register(IEventBus bus) {
        if (!ModList.get().isLoaded(MOD_ID)) {
            return;
        }
        bus.addListener((TickEvent.ServerTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) {
                onServerTickEnd(event.getServer());
            }
        });
        bus.addListener((PlayerEvent.StartTracking event) -> onStartTracking(event.getEntity(), event.getTarget()));
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (event.getEntity() instanceof NumenPlayer companion) {
                STATES.remove(companion.getUUID());
            }
        });
        bus.addListener((ServerStoppedEvent event) -> clearStates());
        Constants.LOG.info("[numen] Epic Fight companion animation input sync enabled.");
    }

    /** 按同伴局部坐标系表示的 Epic Fight 移动输入：forward -> dz（前正后负），strafe -> dx（左正右负）。 */
    record LocalInput(float forward, float strafe) {
        static final LocalInput ZERO = new LocalInput(0.0f, 0.0f);

        boolean isMoving() {
            return Math.abs(forward) > INPUT_EPSILON || Math.abs(strafe) > INPUT_EPSILON;
        }
    }

    static final class MotionState {
        float lastForward;
        float lastStrafe;
        double lastX;
        double lastZ;
        boolean initialized;
        int ticksSinceSync;
    }

    /**
     * 计算应同步给 Epic Fight 的局部移动输入：
     * <ol>
     *   <li>优先使用 {@code Controls.apply} 写入的实体按键输入 {@code (zza, xxa)}；</li>
     *   <li>若无按键输入（例如纯 {@code Controls.impulse} 水平推力或水推），则将本刻世界水平位移
     *       {@code (moveX, moveZ)} 按实体朝向 {@code yRotDeg} 投影到局部前向/左向轴；</li>
     *   <li>低于死区阈值时归零，避免停步后残留抖动。</li>
     * </ol>
     */
    static LocalInput computeInput(float zza, float xxa, double moveX, double moveZ, float yRotDeg,
                                   boolean alive, boolean passenger) {
        if (!alive || passenger) {
            return LocalInput.ZERO;
        }
        float f = sanitizeAxis(zza);
        float s = sanitizeAxis(xxa);
        if (Math.abs(f) > INPUT_EPSILON || Math.abs(s) > INPUT_EPSILON) {
            return new LocalInput(clamp(f), clamp(s));
        }
        double horizSq = moveX * moveX + moveZ * moveZ;
        if (!Double.isFinite(horizSq) || horizSq <= MOVE_EPSILON * MOVE_EPSILON) {
            return LocalInput.ZERO;
        }
        double yawRad = Math.toRadians(yRotDeg);
        double sin = Math.sin(yawRad);
        double cos = Math.cos(yawRad);
        // Minecraft 原版水平前向向量 (-sin, cos)，左向向量 (cos, sin)
        double localForward = moveX * (-sin) + moveZ * cos;
        double localStrafe = moveX * cos + moveZ * sin;
        double len = Math.hypot(localForward, localStrafe);
        if (len <= 1.0E-6) {
            return LocalInput.ZERO;
        }
        float nf = sanitizeAxis((float) (localForward / len));
        float ns = sanitizeAxis((float) (localStrafe / len));
        return new LocalInput(clamp(nf), clamp(ns));
    }

    /** 决定这一刻是否需要发 {@code SPUpdatePlayerInput}：首次、输入变化（含停步归零）、或移动中周期保活。 */
    static boolean shouldSend(MotionState state, LocalInput next) {
        if (!state.initialized) {
            return true;
        }
        if (Math.abs(next.forward() - state.lastForward) > INPUT_EPSILON
                || Math.abs(next.strafe() - state.lastStrafe) > INPUT_EPSILON) {
            return true;
        }
        return next.isMoving() && state.ticksSinceSync >= MOVING_KEEPALIVE_TICKS;
    }

    static void recordSent(MotionState state, LocalInput sent) {
        state.lastForward = sent.forward();
        state.lastStrafe = sent.strafe();
        state.initialized = true;
        state.ticksSinceSync = 0;
    }

    static void clearStates() {
        STATES.clear();
    }

    private static float sanitizeAxis(float v) {
        if (!Float.isFinite(v) || Math.abs(v) <= INPUT_EPSILON) {
            return 0.0f;
        }
        return v;
    }

    private static float clamp(float v) {
        return Math.max(-1.0f, Math.min(1.0f, v));
    }

    private static void onServerTickEnd(MinecraftServer server) {
        if (server == null) {
            return;
        }
        EpicFightBridge ef = resolveBridge();
        if (ef == null) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!(player instanceof NumenPlayer companion)) {
                continue;
            }
            syncCompanion(ef, companion);
        }
    }

    private static void syncCompanion(EpicFightBridge ef, NumenPlayer companion) {
        MotionState state = STATES.computeIfAbsent(companion.getUUID(), ignored -> {
            MotionState created = new MotionState();
            created.lastX = companion.getX();
            created.lastZ = companion.getZ();
            return created;
        });
        double moveX = companion.getX() - state.lastX;
        double moveZ = companion.getZ() - state.lastZ;
        state.lastX = companion.getX();
        state.lastZ = companion.getZ();
        state.ticksSinceSync++;

        LocalInput input = computeInput(companion.zza, companion.xxa, moveX, moveZ, companion.getYRot(),
                companion.isAlive(), companion.isPassenger());
        try {
            ef.updateServerPatch(companion, input);
            if (shouldSend(state, input)) {
                ef.broadcastTracking(companion, input);
                recordSent(state, input);
            }
        } catch (Throwable t) {
            if (!syncErrorLogged) {
                syncErrorLogged = true;
                Constants.LOG.warn("[numen] failed to sync Epic Fight input for companion {} (logged once)",
                        companion.getUUID(), t);
            }
        }
    }

    private static void onStartTracking(Entity trackerEntity, Entity target) {
        if (!(trackerEntity instanceof ServerPlayer tracker) || tracker instanceof NumenPlayer) {
            return;
        }
        if (!(target instanceof NumenPlayer companion)) {
            return;
        }
        EpicFightBridge ef = resolveBridge();
        if (ef == null) {
            return;
        }
        MotionState state = STATES.get(companion.getUUID());
        LocalInput input = state != null && state.initialized
                ? new LocalInput(state.lastForward, state.lastStrafe)
                : computeInput(companion.zza, companion.xxa, 0.0, 0.0, companion.getYRot(),
                        companion.isAlive(), companion.isPassenger());
        try {
            ef.sendToPlayer(tracker, companion, input);
        } catch (Throwable t) {
            if (!syncErrorLogged) {
                syncErrorLogged = true;
                Constants.LOG.warn("[numen] failed to sync initial Epic Fight input for companion {} (logged once)",
                        companion.getUUID(), t);
            }
        }
    }

    private static EpicFightBridge resolveBridge() {
        if (bridgeAttempted) {
            return bridge;
        }
        synchronized (ForgeEpicFightCompat.class) {
            if (bridgeAttempted) {
                return bridge;
            }
            bridgeAttempted = true;
            try {
                bridge = EpicFightBridge.bind();
            } catch (Throwable t) {
                Constants.LOG.warn("[numen] Epic Fight detected, but animation input sync bridge could not bind: {}",
                        t.toString());
            }
            return bridge;
        }
    }

    /**
     * 反射桥接 Epic Fight 20.x：所有反射目标均为 Epic Fight 自身明文类/方法/字段，不经 SRG 混淆。
     * 注意 {@code SPUpdatePlayerInput(entityId, forward, strafe)} 在客户端写入 {@code patch.dz = forward; patch.dx = strafe;}。
     */
    static final class EpicFightBridge {
        private static final Object[] NO_EXTRA_PACKETS = new Object[0];

        private final Constructor<?> spUpdateInputCtor;
        private final Method sendToTracking;
        private final Method sendToPlayer;
        private final Method getServerPlayerPatch;
        private final Field patchDx;
        private final Field patchDz;

        private EpicFightBridge(Constructor<?> spUpdateInputCtor,
                                Method sendToTracking,
                                Method sendToPlayer,
                                Method getServerPlayerPatch,
                                Field patchDx,
                                Field patchDz) {
            this.spUpdateInputCtor = spUpdateInputCtor;
            this.sendToTracking = sendToTracking;
            this.sendToPlayer = sendToPlayer;
            this.getServerPlayerPatch = getServerPlayerPatch;
            this.patchDx = patchDx;
            this.patchDz = patchDz;
        }

        static EpicFightBridge bind() throws ReflectiveOperationException {
            ClassLoader cl = ForgeEpicFightCompat.class.getClassLoader();
            Class<?> packetClass = Class.forName("yesman.epicfight.network.server.SPUpdatePlayerInput", false, cl);
            Constructor<?> ctor = packetClass.getConstructor(int.class, float.class, float.class);

            Class<?> networkClass = Class.forName("yesman.epicfight.network.EpicFightNetworkManager", false, cl);
            Method tracking = networkClass.getMethod("sendToAllPlayerTrackingThisEntity",
                    Object.class, Entity.class, Object[].class);
            Method toPlayer = networkClass.getMethod("sendToPlayer",
                    Object.class, ServerPlayer.class, Object[].class);

            Class<?> capsClass = Class.forName("yesman.epicfight.world.capabilities.EpicFightCapabilities", false, cl);
            Method getPatch = capsClass.getMethod("getServerPlayerPatch", ServerPlayer.class);

            Class<?> playerPatchClass = Class.forName(
                    "yesman.epicfight.world.capabilities.entitypatch.player.PlayerPatch", false, cl);
            Field dx = playerPatchClass.getField("dx");
            Field dz = playerPatchClass.getField("dz");
            return new EpicFightBridge(ctor, tracking, toPlayer, getPatch, dx, dz);
        }

        void updateServerPatch(ServerPlayer companion, LocalInput input) throws ReflectiveOperationException {
            Object patch = getServerPlayerPatch.invoke(null, companion);
            if (patch != null) {
                patchDx.setDouble(patch, input.strafe());
                patchDz.setDouble(patch, input.forward());
            }
        }

        Object newPacket(int entityId, LocalInput input) throws ReflectiveOperationException {
            return spUpdateInputCtor.newInstance(entityId, input.forward(), input.strafe());
        }

        void broadcastTracking(ServerPlayer companion, LocalInput input) throws ReflectiveOperationException {
            Object packet = newPacket(companion.getId(), input);
            sendToTracking.invoke(null, packet, companion, NO_EXTRA_PACKETS);
        }

        void sendToPlayer(ServerPlayer tracker, ServerPlayer companion, LocalInput input)
                throws ReflectiveOperationException {
            Object packet = newPacket(companion.getId(), input);
            sendToPlayer.invoke(null, packet, tracker, NO_EXTRA_PACKETS);
        }
    }
}
