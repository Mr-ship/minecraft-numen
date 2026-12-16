package com.dwinovo.numen.plugins.minecraft.task.move;

import com.dwinovo.numen.api.sdk.Doc;
import com.dwinovo.numen.api.sdk.ServerCall;
import com.dwinovo.numen.api.task.Activity;
import com.dwinovo.numen.api.task.TaskRecord;

/**
 * {@code minecraft.move.crouch}：原地保持下蹲（潜伏/藏身/观察），或做经典的连续蹲起打招呼动作（{@code nod = true}）。
 */
public final class CrouchTaskRecord extends TaskRecord<CrouchTaskRecord.Crouched> {

    public static final double DEFAULT_SECONDS = 3.0;
    public static final double MIN_SECONDS = 0.5;
    public static final double MAX_SECONDS = 60.0;
    public static final int DEFAULT_NODS = 3;
    public static final int NOD_DOWN_TICKS = 5;
    public static final int NOD_UP_TICKS = 4;
    private static final long GRACE_TICKS = 40L;

    @Doc("Result of crouching in place or doing crouch-nods.")
    public record Crouched(
            @Doc("Mode performed: hold or nod.") String mode,
            @Doc("Elapsed duration in seconds.") double seconds,
            @Doc("Number of crouch-nod cycles completed (0 for hold mode).") int nods) {}

    /** 请求的保持秒数（nod 模式下为计划总时长）。 */
    public final double seconds;
    /** true 表示经典 MC 连续蹲起打招呼/示好；false 表示原地按住潜行键保持蹲姿。 */
    public final boolean nod;
    /** 计划总刻数。 */
    public final long totalTicks;
    /** nod 模式蹲起次数。 */
    public final int nodCount;

    public CrouchTaskRecord(ServerCall call, double seconds, boolean nod) {
        this(call, clampSeconds(seconds), nod, nod ? DEFAULT_NODS : 0);
    }

    private CrouchTaskRecord(ServerCall call, double clampedSeconds, boolean nod, int nodCount) {
        super(call, call.her().level().getGameTime() + computeTicks(clampedSeconds, nod, nodCount) + GRACE_TICKS);
        this.seconds = nod ? Math.round((computeTicks(clampedSeconds, true, nodCount) / 20.0) * 10.0) / 10.0 : clampedSeconds;
        this.nod = nod;
        this.nodCount = nodCount;
        this.totalTicks = computeTicks(clampedSeconds, nod, nodCount);
    }

    private static double clampSeconds(double s) {
        if (Double.isNaN(s) || Double.isInfinite(s)) {
            return DEFAULT_SECONDS;
        }
        return Math.max(MIN_SECONDS, Math.min(MAX_SECONDS, s));
    }

    private static long computeTicks(double clampedSeconds, boolean nod, int nodCount) {
        if (nod) {
            return (long) Math.max(1, nodCount) * (NOD_DOWN_TICKS + NOD_UP_TICKS);
        }
        return Math.max(10L, Math.round(clampedSeconds * 20.0));
    }

    @Override
    public String describe() {
        return nod ? "crouch-nodding hello (" + nodCount + "x)" : "crouching for " + seconds + "s";
    }

    @Override
    public Activity activity() {
        if (nod) {
            return Activity.of("numen_minecraft.activity.crouch_nod");
        }
        Object shown = seconds == Math.rint(seconds) ? (Object) (long) seconds : (Object) seconds;
        return Activity.of("numen_minecraft.activity.crouch", shown);
    }
}
