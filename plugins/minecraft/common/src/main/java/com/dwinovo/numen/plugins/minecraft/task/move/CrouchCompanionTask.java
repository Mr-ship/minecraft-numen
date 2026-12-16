package com.dwinovo.numen.plugins.minecraft.task.move;

import com.dwinovo.numen.api.entity.Controls;
import com.dwinovo.numen.api.entity.NumenPlayer;
import com.dwinovo.numen.api.task.TaskState;
import com.dwinovo.numen.plugins.minecraft.task.base.AbstractCompanionTask;
import net.minecraft.server.level.ServerPlayer;

/**
 * {@code minecraft.move.crouch} 的身体执行器：
 * <ul>
 *   <li>保持蹲姿模式：原地松开移动键并持续按住 {@link Controls.Key#SNEAK}，有主人在附近时自然朝向主人；</li>
 *   <li>连续蹲起模式（{@code nod = true}）：做出经典 MC 玩家连蹲起打招呼/示好节奏，总计 3 下后松开下蹲。</li>
 * </ul>
 */
public final class CrouchCompanionTask extends AbstractCompanionTask<CrouchTaskRecord, CrouchTaskRecord.Crouched> {

    private long startedAt = -1L;
    private int ticksRun;

    public CrouchCompanionTask(NumenPlayer player, CrouchTaskRecord record) {
        super(player, record);
    }

    @Override
    protected void onStart() {
        startedAt = player.level().getGameTime();
        ticksRun = 0;
        player.controls().stop();
        player.controls().press(Controls.Key.SNEAK);
        faceOwnerIfNearby();
    }

    @Override
    protected TaskState onTick() {
        faceOwnerIfNearby();
        if (r.nod) {
            int cycle = CrouchTaskRecord.NOD_DOWN_TICKS + CrouchTaskRecord.NOD_UP_TICKS;
            int phase = ticksRun % cycle;
            player.controls().set(Controls.Key.SNEAK, phase < CrouchTaskRecord.NOD_DOWN_TICKS);
        } else {
            player.controls().press(Controls.Key.SNEAK);
        }
        ticksRun++;
        if (ticksRun >= r.totalTicks) {
            player.controls().release(Controls.Key.SNEAK);
            succeed();
            return TaskState.SUCCESS;
        }
        return TaskState.RUNNING;
    }

    private void faceOwnerIfNearby() {
        ServerPlayer owner = player.resolveOwnerPlayer();
        if (owner != null && owner.level() == player.level() && player.distanceToSqr(owner) <= 256.0) {
            player.look().at(owner.getEyePosition());
            return;
        }
        // 联机场景：主人不在身边时，自然面向 16 格内最近的真实玩家
        if (player.getServer() == null) return;
        ServerPlayer nearest = null;
        double bestDist = 256.0;
        for (ServerPlayer peer : player.getServer().getPlayerList().getPlayers()) {
            if (peer instanceof NumenPlayer || peer.level() != player.level()) continue;
            double d = player.distanceToSqr(peer);
            if (d < bestDist) {
                bestDist = d;
                nearest = peer;
            }
        }
        if (nearest != null) {
            player.look().at(nearest.getEyePosition());
        }
    }

    private double elapsedSeconds() {
        long elapsed = startedAt < 0 ? ticksRun : Math.max(ticksRun, player.level().getGameTime() - startedAt);
        return Math.round((elapsed / 20.0) * 10.0) / 10.0;
    }

    private int completedNods() {
        if (!r.nod) {
            return 0;
        }
        int cycle = CrouchTaskRecord.NOD_DOWN_TICKS + CrouchTaskRecord.NOD_UP_TICKS;
        return Math.min(r.nodCount, ticksRun / cycle);
    }

    @Override
    protected CrouchTaskRecord.Crouched value() {
        return new CrouchTaskRecord.Crouched(r.nod ? "nod" : "hold", elapsedSeconds(), completedNods());
    }

    @Override
    protected void cleanup() {
        super.cleanup();
        player.controls().release(Controls.Key.SNEAK);
    }

    @Override
    protected String successMessage() {
        return r.nod
                ? "did " + r.nodCount + " crouch-nods in " + elapsedSeconds() + "s"
                : "crouched for " + elapsedSeconds() + "s";
    }

    @Override
    protected String cancelledMessage() {
        return "stopped crouching after " + elapsedSeconds() + "s";
    }
}
