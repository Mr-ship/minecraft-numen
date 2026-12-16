package com.dwinovo.numen.plugins.minecraft.pathing.drive;

import java.util.List;

import com.dwinovo.numen.plugins.minecraft.pathing.plan.CostModel;
import com.dwinovo.numen.plugins.minecraft.pathing.plan.Maneuver;
import com.dwinovo.numen.plugins.minecraft.pathing.plan.MoveKind;
import com.dwinovo.numen.plugins.minecraft.pathing.spec.RouteSpec;
import com.dwinovo.numen.plugins.minecraft.pathing.world.BodyStats;
import com.dwinovo.numen.plugins.minecraft.pathing.world.Footing;
import com.dwinovo.numen.plugins.minecraft.pathing.world.Kinematics;
import com.dwinovo.numen.plugins.minecraft.pathing.world.Semantics;
import com.dwinovo.numen.plugins.minecraft.pathing.world.Stepping;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;

/**
 * 步态:一步怎么走——疾不疾跑、走完这一步带不带着冲劲进下一步还是收脚。疾跑与收脚全模块只在这里定,控制器照做;
 * 价钱那一头只问"这一步物理上跑不跑得起来"({@link Maneuver#runnable}),也是这里读的同一个事实。
 * 判据来自路线上相邻两步的事实与脚下的世界。收脚停得准、拐弯不侧滑({@link Steering}),所以落点再窄、前面要拐弯,都不用为了
 * "停不停得住"提前慢下来:
 * <ul>
 *   <li><b>疾跑</b>:身体跑得动(饱食度够),这一步物理上跑得起来({@link Maneuver#runnable}),路径两侧站得稳
 *       ({@link Stepping#flanked}:一侧是空着的落坑,疾跑时歪一点就踩空),就跑——起跳不打断疾跑(原版疾跑跳),上一格、下一级也跑
 *       (疾跑走出边沿,只在冲劲带进下一步时:要在落点上收脚的下一级不在跑动里;下落不在跑动里);跑酷要助跑({@link Maneuver#runUp})就跑。
 *       身体此刻饿不饿、撞没撞墙,由按键照原版客户端的规矩再管一道({@link com.dwinovo.numen.api.entity.Controls});</li>
 *   <li><b>带着冲劲进下一步</b>({@link Stride#flows}),否则这一步在落点上收脚:这一步没有水平方向(垫柱、向下挖),没有冲劲可带;下一步要先原地改地形、下一步贴着落坑、起步或
 *       落点不在地上(水里、攀着没有地面可借力)、这一步是自由下落(飘得太远)、下一步不是平地上的走法,都收脚;下一级与跑酷离地之后冲劲
 *       带着身子往前飘,空中转不了身,只有下一步朝同一个方向才接得住(冲过了头也还在路上);下一级冲出去要落在这一步的落点那一列的支撑上
 *       ({@link #landsOnFooting}),擦着边沿落下去认不出落在哪一步,就收脚。</li>
 * </ul>
 */
final class Gait {

    /** 一步的步态：是否疾跑、是否带冲劲进下一步、是否保持潜行蹲走。 */
    record Stride(boolean sprint, boolean flows, boolean sneak) {
        Stride(boolean sprint, boolean flows) {
            this(sprint, flows, false);
        }
    }

    private Gait() {}

    /**
     * 这一步的步态。先看 {@link RouteSpec#pace()}：
     * <ul>
     *   <li>{@link RouteSpec.Pace#SNEAK}：地面潜行蹲走，绝不疾跑也不滑步带冲劲；</li>
     *   <li>{@link RouteSpec.Pace#SPRINT}：积极疾跑，放宽普通 1~2 格地形起伏的侧边检查，仅避开深坑（>=3 格）或岩浆等高危侧边；</li>
     *   <li>{@link RouteSpec.Pace#AUTO}：标准安全疾跑护栏。</li>
     * </ul>
     */
    static Stride stride(BlockGetter level, CostModel model, Maneuver previous, List<Maneuver> steps) {
        Maneuver m = steps.get(0);
        List<Maneuver> following = steps.subList(1, steps.size());
        RouteSpec.Pace pace = model.spec().pace();
        if (pace == RouteSpec.Pace.SNEAK) {
            boolean crouchStep = m.kind() == MoveKind.WALK || m.kind() == MoveKind.DIAGONAL || m.kind() == MoveKind.ASCEND;
            return new Stride(false, false, crouchStep && !m.wading());
        }
        BodyStats body = model.body().stats();
        Maneuver next = following.isEmpty() ? null : following.get(0);
        if (model.maySprint() && canRun(level, body, pace, previous, m, next)) {
            if (flows(level, model, true, pace, m, following)) {
                return new Stride(true, true, false);
            }
            // 在落点上收脚而疾跑:走出边沿的下一级不带冲劲就是走出去,没有"跑到落点再停"的疾跑
            if (m.kind() != MoveKind.DESCEND) {
                return new Stride(true, false, false);
            }
        }
        return new Stride(false, flows(level, model, false, pace, m, following), false);
    }

    /**
     * 这一步能不能在跑动里走:跑酷要助跑就跑;平走、斜走、上一级、下一级要物理上跑得起来、路径两侧安全;下落、攀、游、垫、挖不在跑动里。
     * 下一级只有带着冲劲走出去({@link #stride} 里 {@code flows})才真的跑。
     */
    private static boolean canRun(BlockGetter level, BodyStats body, RouteSpec.Pace pace, Maneuver before, Maneuver m, Maneuver after) {
        return switch (m.kind()) {
            case PARKOUR -> true;
            case WALK, DIAGONAL, ASCEND, DESCEND -> m.runnable()
                    && (pace == RouteSpec.Pace.SPRINT
                            ? sprintSideSafe(level, body, m)
                            : flanked(level, body, before, m, after));
            case FALL, PILLAR, DOWNWARD, CLIMB, SWIM, TAKEOFF, FLY, LAND -> false;
        };
    }

    /**
     * 积极疾跑模式（{@link RouteSpec.Pace#SPRINT}）下的旁侧护栏：
     * 普通 1~2 格小坡/林地起伏照常疾跑，只有旁侧出现 >= 3 格深坑或紧邻岩浆/伤身方块时才收脚防摔。
     */
    private static boolean sprintSideSafe(BlockGetter level, BodyStats body, Maneuver m) {
        int y = Footing.cellOf(Math.max(m.start().feetY(), m.landing().feetY()));
        int dx = m.heading().dx();
        int dz = m.heading().dz();
        if (dx != 0 && dz != 0) {
            return sideColumnSafeForSprint(level, body, m.from().getX() + dx, y, m.from().getZ())
                    && sideColumnSafeForSprint(level, body, m.from().getX(), y, m.from().getZ() + dz);
        }
        return sideColumnSafeForSprint(level, body, m.from().getX() + dz, y, m.from().getZ() + dx)
                && sideColumnSafeForSprint(level, body, m.from().getX() - dz, y, m.from().getZ() - dx)
                && sideColumnSafeForSprint(level, body, m.to().getX() + dz, y, m.to().getZ() + dx)
                && sideColumnSafeForSprint(level, body, m.to().getX() - dz, y, m.to().getZ() - dx);
    }

    private static boolean sideColumnSafeForSprint(BlockGetter level, BodyStats body, int x, int y, int z) {
        BlockPos probe = new BlockPos(x, y, z);
        if (Semantics.isAny(level, probe, java.util.EnumSet.of(Semantics.Kind.LAVA, Semantics.Kind.HAZARD))
                || Semantics.isAny(level, probe.below(), java.util.EnumSet.of(Semantics.Kind.LAVA, Semantics.Kind.HAZARD))) {
            return false;
        }
        // 旁侧 y / y-1 / y-2 任意一层有落脚点或有墙阻挡即安全（放过 1~2 格自然地形起伏，拦住 >=3 格深坑）
        return !Double.isNaN(Footing.height(level, body, x, y, z))
                || !Double.isNaN(Footing.height(level, body, x, y - 1, z))
                || !Double.isNaN(Footing.height(level, body, x, y - 2, z))
                || !com.dwinovo.numen.plugins.minecraft.pathing.world.Clearance.fits(level, body, x, y, z);
    }

    /** 疾跑({@code sprinting})或平走的冲劲走完 {@code m} 进下一步,接不接得住。 */
    private static boolean flows(BlockGetter level, CostModel model, boolean sprinting, RouteSpec.Pace pace, Maneuver m, List<Maneuver> following) {
        Maneuver next = following.isEmpty() ? null : following.get(0);
        if (next == null || !m.heading().horizontal() || !next.edits().isEmpty() || !m.landing().grounded() || m.wading()
                || !next.start().grounded() || m.kind() == MoveKind.FALL) {
            return false;
        }
        boolean flat = switch (next.kind()) {
            // 下一步贴着落坑就不带（SPRINT 模式同样放过 1~2 格自然起伏）
            case WALK, DIAGONAL, ASCEND -> pace == RouteSpec.Pace.SPRINT
                    ? sprintSideSafe(level, model.body().stats(), next)
                    : flanked(level, model.body().stats(), m, next, following.size() > 1 ? following.get(1) : null);
            case DESCEND, FALL, PARKOUR -> true;
            case PILLAR, DOWNWARD, CLIMB, SWIM, TAKEOFF, FLY, LAND -> false;
        };
        if (!flat) {
            return false;
        }
        boolean sameWay = next.heading().dx() == m.heading().dx() && next.heading().dz() == m.heading().dz();
        return switch (m.kind()) {
            case DESCEND -> sameWay && landsOnFooting(model, sprinting, m, next);
            case PARKOUR -> sameWay;
            default -> true;
        };
    }

    /**
     * 带着冲劲走出边沿的下一级,落在这一步的落点上({@link Kinematics#dropLanding},连落地那一刻自己的水平挪动):身子还压着落点那一列的支撑,
     * 才认得出落在了这一步、才收得住。落过了这一列的外沿(再加半个身宽),身子擦着支撑的边沿落下一刻就滑出去——认步({@link Tracker})
     * 认不出它落在了哪一步,冲劲又没人收,一路滑下去。飘得再远也不能算作落在后面连着的下一级上:身子下落到这一步的落点那一层时,
     * 压着这一步的支撑就落在它上面,不会飘过去。下一步是平的(平走、上一级),落点那一列后面还连着下一步的脚下,落进下一列也行。
     */
    private static boolean landsOnFooting(CostModel model, boolean sprinting, Maneuver m, Maneuver next) {
        BodyStats body = model.body().stats();
        double half = body.width() / 2;
        double speed = sprinting ? Kinematics.sprintSpeed(body) : Kinematics.walkSpeed(body);
        double landing = Kinematics.dropLanding(body.gravity(), 0.5 + half, speed, Kinematics.pushAcceleration(body, sprinting),
                Kinematics.airAcceleration(sprinting), m.drop());
        boolean flatNext = next.kind() == MoveKind.WALK || next.kind() == MoveKind.ASCEND;
        return Double.isNaN(landing) || landing <= 1.5 + (flatNext ? 1 : 0) + half;
    }

    private static boolean flanked(BlockGetter level, BodyStats body, Maneuver before, Maneuver m, Maneuver after) {
        return Stepping.flanked(level, body, m.from(), m.start().feetY(), m.to(), m.landing().feetY(), m.heading().dx(), m.heading().dz(),
                inLine(before, m, after));
    }

    /**
     * 身体沿着一条直线走过这一步:前后两步和它朝同一个方向,都是平走、上一级、下一级(落脚的步子、跑酷、斜走、转弯处都不算)。
     * 直线上身体不会歪出中心线({@link Stepping#flanked})。
     */
    private static boolean inLine(Maneuver before, Maneuver m, Maneuver after) {
        return before != null && after != null && alongLine(before, m) && alongLine(m, after);
    }

    private static boolean alongLine(Maneuver a, Maneuver b) {
        return a.heading().dx() == b.heading().dx() && a.heading().dz() == b.heading().dz() && walkingKind(a) && walkingKind(b);
    }

    private static boolean walkingKind(Maneuver m) {
        return m.kind() == MoveKind.WALK || m.kind() == MoveKind.ASCEND || m.kind() == MoveKind.DESCEND;
    }
}
