package com.dwinovo.numen.api.task.chain;

import com.dwinovo.numen.api.config.ReflexConfig;
import com.dwinovo.numen.api.entity.Controls;
import com.dwinovo.numen.api.entity.Look;
import com.dwinovo.numen.api.entity.NumenPlayer;
import com.dwinovo.numen.api.task.Task;
import com.dwinovo.numen.api.task.TaskState;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * 活人空闲微动作姿态链（第 4 层最末位，排在 {@link GlancePose} 与 {@link SpeakingLookChain} 之后）：
 * <ul>
 *   <li>只在完全没有反射、同步动作、当前任务、看场景和说话看人时才生效，随时让位；</li>
 *   <li>只通过平滑颈部转头（{@link Look#steer}）和偶发短蹲起表现“活在世界里”的感觉，绝不擅自走离原地，
 *       既彻底告别死盯前方的木桩感，又绝不干扰站位/寻路任务；</li>
 *   <li>自然行为：附近有主人走动时偶尔自然看一眼、附近有生物经过时瞥一眼、无动静时带随机停顿缓慢环顾四周、
 *       黄昏/夜晚偶尔抬头看天、主人在近旁时极低频轻蹲起打招呼。</li>
 * </ul>
 */
public final class AmbientPresenceChain implements Task {

    private static final double OWNER_LOOK_RANGE = 10.0;
    private static final double ENTITY_GLANCE_RANGE = 8.0;
    private static final double GREET_CROUCH_RANGE = 5.5;
    private static final int IDLE_WARMUP_TICKS = 30;
    private static final int CROUCH_DURATION_TICKS = 8;

    private final Random random = new Random();
    private int consecutiveIdleTicks;
    private long nextRetargetTick = Long.MIN_VALUE;
    private float targetYaw;
    private float targetPitch;
    private boolean hasTarget;
    private int crouchTicksLeft;
    private long nextCrouchAllowedTick = Long.MIN_VALUE;

    @Override
    public boolean canRun(NumenPlayer companion) {
        if (!ReflexConfig.current().enableAmbientPresence()) {
            reset();
            return false;
        }
        return !companion.isDeadOrDying() && !companion.isSleeping();
    }

    @Override
    public TaskState tick(NumenPlayer companion) {
        consecutiveIdleTicks++;
        if (consecutiveIdleTicks < IDLE_WARMUP_TICKS) {
            return TaskState.RUNNING;
        }
        long now = companion.level().getGameTime();

        // 偶发短蹲起收尾（绝不粘滞潜行键）
        if (crouchTicksLeft > 0) {
            crouchTicksLeft--;
            if (crouchTicksLeft > 0) {
                companion.controls().press(Controls.Key.SNEAK);
            } else {
                companion.controls().release(Controls.Key.SNEAK);
            }
        }

        if (!hasTarget || now >= nextRetargetTick) {
            pickNextLookTarget(companion, now);
        }

        if (hasTarget) {
            companion.look().steer(targetYaw, targetPitch);
        }
        return TaskState.RUNNING;
    }

    private void pickNextLookTarget(NumenPlayer companion, long now) {
        Vec3 eye = companion.getEyePosition();
        ServerPlayer owner = companion.resolveOwnerPlayer();

        // 1. 主人在近旁时，约 45% 概率自然转头看主人一眼（不死盯，看 2~3.5 秒后再移开）
        if (owner != null && owner.level() == companion.level()
                && owner.distanceTo(companion) <= OWNER_LOOK_RANGE
                && random.nextInt(100) < 45) {
            Vec3 target = owner.getEyePosition();
            aimAt(eye, target);
            nextRetargetTick = now + 45 + random.nextInt(35);
            // 主人离得很近且久未打招呼时，偶尔做一次老玩家经典轻蹲起
            if (owner.distanceTo(companion) <= GREET_CROUCH_RANGE
                    && now >= nextCrouchAllowedTick
                    && random.nextInt(100) < 18) {
                crouchTicksLeft = CROUCH_DURATION_TICKS;
                nextCrouchAllowedTick = now + 400 + random.nextInt(400);
            }
            return;
        }

        // 2. 附近有活物（动物/同伴/村民等）时，约 30% 概率自然瞥一眼
        if (random.nextInt(100) < 30) {
            AABB box = companion.getBoundingBox().inflate(ENTITY_GLANCE_RANGE, 4.0, ENTITY_GLANCE_RANGE);
            List<LivingEntity> nearby = companion.level().getEntitiesOfClass(LivingEntity.class, box,
                    e -> e != companion && e.isAlive() && !e.isSpectator());
            if (!nearby.isEmpty()) {
                nearby.sort(Comparator.comparingDouble(companion::distanceToSqr));
                aimAt(eye, nearby.get(0).getEyePosition());
                nextRetargetTick = now + 35 + random.nextInt(35);
                return;
            }
        }

        // 3. 黄昏/夜晚抬头看天或自然左右环顾四周（非匀速，带真实玩家停顿节奏）
        long timeOfDay = companion.level().getServer().overworld().getOverworldClockTime() % 24000L;
        boolean duskOrNight = timeOfDay >= 12000L && timeOfDay <= 23000L;
        float baseYaw = companion.getYRot();
        float deltaYaw = (random.nextFloat() * 2.0f - 1.0f) * 52.0f;
        if (Math.abs(deltaYaw) < 14.0f) {
            deltaYaw = deltaYaw >= 0 ? 18.0f : -18.0f;
        }
        targetYaw = Mth.wrapDegrees(baseYaw + deltaYaw);
        if (duskOrNight && random.nextInt(100) < 25) {
            targetPitch = -22.0f - random.nextFloat() * 16.0f;
        } else {
            targetPitch = (random.nextFloat() * 2.0f - 1.0f) * 14.0f;
        }
        hasTarget = true;
        nextRetargetTick = now + 55 + random.nextInt(65);
    }

    private void aimAt(Vec3 eye, Vec3 target) {
        targetYaw = Look.yawOf(target.x - eye.x, target.z - eye.z);
        targetPitch = Mth.clamp(Look.pitchOf(target.x - eye.x, target.y - eye.y, target.z - eye.z), -40.0f, 40.0f);
        hasTarget = true;
    }

    private void reset() {
        consecutiveIdleTicks = 0;
        hasTarget = false;
        crouchTicksLeft = 0;
    }

    @Override
    public void stop(NumenPlayer companion, StopReason why) {
        if (crouchTicksLeft > 0) {
            companion.controls().release(Controls.Key.SNEAK);
        }
        reset();
    }

    @Override
    public String name() {
        return "ambient_presence";
    }
}
