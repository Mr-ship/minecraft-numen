package com.dwinovo.numen.api.affinity;

import com.dwinovo.numen.api.NumenPlugins;
import com.dwinovo.numen.api.sdk.ApiRegistry;
import com.dwinovo.numen.api.sdk.ApiTester;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompanionAffinityTest {

    @Test
    void mapsAllSixRelationshipTiersAccurately() {
        assertEquals(AffinityTier.HOSTILE, AffinityTier.of(-100));
        assertEquals(AffinityTier.HOSTILE, AffinityTier.of(-50));
        assertEquals(AffinityTier.RESENTFUL, AffinityTier.of(-49));
        assertEquals(AffinityTier.RESENTFUL, AffinityTier.of(-15));
        assertEquals(AffinityTier.DISTANT, AffinityTier.of(-14));
        assertEquals(AffinityTier.DISTANT, AffinityTier.of(14));
        assertEquals(AffinityTier.COMPANION, AffinityTier.of(15));
        assertEquals(AffinityTier.COMPANION, AffinityTier.of(44));
        assertEquals(AffinityTier.CLOSE_FRIEND, AffinityTier.of(45));
        assertEquals(AffinityTier.CLOSE_FRIEND, AffinityTier.of(79));
        assertEquals(AffinityTier.SOULMATE, AffinityTier.of(80));
        assertEquals(AffinityTier.SOULMATE, AffinityTier.of(100));
    }

    @Test
    void startsFullForOwnerAndNeutralForOtherPlayersWithAsymmetricRecovery() {
        CompanionAffinity owner = CompanionAffinity.forOwner();
        assertEquals(100, owner.score(), "对创建它的主人默认初始满好感 100");
        assertEquals(AffinityTier.SOULMATE, owner.tier());

        CompanionAffinity friend = CompanionAffinity.forOtherPlayer();
        assertEquals(15, friend.score(), "对其他联机玩家默认初始一般好感 15");
        assertEquals(AffinityTier.COMPANION, friend.tier());

        // 伤害信任扣分干脆痛快（单次最多 -30）
        CompanionAffinity.Adjustment hit1 = owner.adjust(-50, "背刺抢装备", "炸毛", 1000L, true);
        assertEquals(-30, hit1.delta(), "单次扣分上限 -30");
        assertEquals(70, hit1.afterScore());
        assertTrue(hit1.tierChanged());
        assertEquals(AffinityTier.CLOSE_FRIEND, hit1.afterTier());

        // 连续欺负很快掉到反目与敌对
        owner.adjust(-30, "继续打我", "炸毛", 1100L, true); // 40
        owner.adjust(-30, "再打我", "炸毛", 1200L, true);   // 10 (DISTANT, < 40 信任受损)
        owner.adjust(-30, "骂我赶走我", "炸毛", 1300L, true); // -20 (RESENTFUL)
        owner.adjust(-30, "彻底闹掰", "炸毛", 1400L, true);   // -50 (HOSTILE)
        assertEquals(-50, owner.score());
        assertEquals(AffinityTier.HOSTILE, owner.tier());

        // 信任受损期（< 40）恢复有明显阻力：单次普通加分最多 +5
        CompanionAffinity.Adjustment apology1 = owner.adjust(20, "诚恳道歉送肉", "冷淡", 5000L, true);
        assertEquals(5, apology1.delta(), "低好感伤痕期普通加分封顶 +5");
        assertTrue(apology1.dampened());
        assertEquals(-45, apology1.afterScore());

        // 60 秒（1200 tick）冷却期内连刷礼物收益大幅衰减（最多 +2）
        CompanionAffinity.Adjustment spam = owner.adjust(10, "马上再塞十块面包", "敷衍", 5100L, true);
        assertEquals(2, spam.delta(), "恢复冷却期内防刷屏最多 +2");
        assertTrue(spam.dampened());
        assertEquals(-43, spam.afterScore());

        // 过了冷却后完成心愿恢复幅度高于普通送礼，但伤痕期仍封顶 +8
        CompanionAffinity.Adjustment wishDone = owner.adjust(20, "完成心愿：陪我去挖钻", "缓和", 7000L, true, true);
        assertEquals(8, wishDone.delta(), "伤痕期完成心愿封顶 +8");
        assertEquals(-35, wishDone.afterScore());

        // 绝对上下限校验
        owner.setScore(-999, "极限下限", 8000L);
        assertEquals(-100, owner.score());
        owner.setScore(999, "极限上限", 8100L);
        assertEquals(100, owner.score());
    }

    @Test
    void savedDataIsolatesEveryMultiplayerPlayerAndMigratesLegacySaves() {
        UUID companion = UUID.randomUUID();
        UUID ownerUuid = UUID.randomUUID();
        UUID friendA = UUID.randomUUID();
        UUID friendB = UUID.randomUUID();

        AffinitySavedData store = new AffinitySavedData();
        CompanionAffinity ownerRec = store.forCompanionPlayer(companion, ownerUuid, true, "OwnerPlayer");
        CompanionAffinity friendARec = store.forCompanionPlayer(companion, friendA, false, "Alex");
        CompanionAffinity friendBRec = store.forCompanionPlayer(companion, friendB, false, "Bob");

        assertEquals(100, ownerRec.score());
        assertEquals(15, friendARec.score());
        assertEquals(15, friendBRec.score());

        // 朋友 Alex 打同伴掉进敌对，并被记仇；朋友 Bob 送礼物涨好感；主人依旧满好感 100 互不干扰！
        friendARec.adjust(-30, "手欠打我", "炸毛", 100L, true);
        friendARec.adjust(-30, "还打我", "炸毛", 200L, true);
        friendARec.addWish("跟我道歉并赔三块烤牛排", 250L);
        friendBRec.adjust(5, "送了火把和面包", "开心", 300L, true);

        assertEquals(100, ownerRec.score(), "朋友惹祸绝不扣主人好感");
        assertEquals(-45, friendARec.score());
        assertEquals(AffinityTier.RESENTFUL, friendARec.tier());
        assertEquals(20, friendBRec.score());
        assertTrue(ownerRec.wishes().isEmpty(), "心愿单按玩家完全隔离");
        assertEquals(1, friendARec.wishes().size());

        // NBT 完整持久化往返
        CompoundTag saved = store.save(new CompoundTag());
        AffinitySavedData reloaded = AffinitySavedData.load(saved);
        assertEquals(100, reloaded.forCompanionPlayer(companion, ownerUuid, true, "OwnerPlayer").score());
        assertEquals(-45, reloaded.forCompanionPlayer(companion, friendA, false, "Alex").score());
        assertEquals("Alex", reloaded.forCompanionPlayer(companion, friendA, false, "").playerName());
        assertEquals(20, reloaded.forCompanionPlayer(companion, friendB, false, "Bob").score());
        assertEquals(1, reloaded.forCompanionPlayer(companion, friendA, false, "Alex").wishes().size());

        // 验证旧版单人格式自动迁移到主人 UUID 名下
        UUID legacyComp = UUID.randomUUID();
        UUID legacyOwner = UUID.randomUUID();
        CompanionAffinity oldSolo = CompanionAffinity.forOwner();
        oldSolo.setScore(66, "旧单人档案", 50L);
        CompoundTag legacyRoot = new CompoundTag();
        CompoundTag legacyComps = new CompoundTag();
        legacyComps.put(legacyComp.toString(), oldSolo.save());
        legacyRoot.put("companions", legacyComps);

        AffinitySavedData migrated = AffinitySavedData.load(legacyRoot);
        assertEquals(66, migrated.forCompanionPlayer(legacyComp, legacyOwner, true, "LegacyOwner").score());
        assertEquals(15, migrated.forCompanionPlayer(legacyComp, friendA, false, "Alex").score(),
                "旧档迁移后新朋友依旧从 15 起步");
    }

    @Test
    void managesWishesAndLedgerCapacities() {
        CompanionAffinity data = CompanionAffinity.forOwner();
        CompanionAffinity.Wish w1 = data.addWish("给我两块烤牛排", 10L);
        CompanionAffinity.Wish w2 = data.addWish("带我去下界看看", 20L);
        CompanionAffinity.Wish w3 = data.addWish("比比谁先挖到钻石", 30L);
        CompanionAffinity.Wish w4 = data.addWish("跟我道个歉", 40L);
        assertEquals(CompanionAffinity.MAX_WISHES, data.wishes().size());
        assertNull(data.removeWish(w1.id()));
        assertNotNull(data.removeWish(w2.id()));
        assertNotNull(data.removeWish(w3.title()));
        assertEquals(1, data.wishes().size());
        assertEquals(w4.id(), data.wishes().get(0).id());

        for (int i = 0; i < 12; i++) {
            data.adjust(-1, "互动#" + i, null, i * 10L, true);
        }
        assertEquals(CompanionAffinity.MAX_LEDGER, data.ledger().size());
        assertEquals("互动#11", data.ledger().get(CompanionAffinity.MAX_LEDGER - 1).reason());
    }

    @Test
    void roundTripsThroughNbtAndRendersSafeXml() {
        CompanionAffinity original = CompanionAffinity.forOtherPlayer();
        original.rememberName("Steve");
        original.setScore(50, "测试基准", 100L);
        original.updateProfile("傲娇", List.of("烤牛排", "钻石"), List.of("被偷袭"));
        original.addWish("找块\"西瓜\" & 蛋糕", 500L);
        original.adjust(12, "挡了<苦力怕>", "开心", 2000L, true); // 正常期封顶 +8 -> 58

        CompoundTag saved = original.save();
        CompanionAffinity restored = CompanionAffinity.load(saved);
        assertEquals(original, restored);
        assertEquals("Steve", restored.playerName());
        assertEquals(2000L, restored.lastGainDayTime(), "加分冷却时间随 NBT 持久化");

        String xml = restored.toPeerXml("player@ab12cd (Steve)", false);
        assertTrue(xml.startsWith("<rel "));
        assertTrue(xml.contains("player=\"player@ab12cd (Steve)\""));
        assertTrue(xml.contains("role=\"other\""));
        assertTrue(xml.contains("score=\"58\""));
        assertTrue(xml.contains("tier=\"close_friend\""));
        assertTrue(xml.contains("mood=\"开心\""));
        assertTrue(xml.contains("&quot;西瓜&quot; &amp; 蛋糕"));
        assertTrue(xml.contains("&lt;苦力怕&gt;"));
        assertFalse(xml.contains("\n"));
    }

    @Test
    void proximityRulesProtectCloseAlliesAndAlertOnArmedHostiles() {
        // 高好感（>=60）：低于 35% 必触发；35~50% 有敌怪或着火触发；普通好感（15/50）不触发护主
        assertTrue(AffinityEvents.isAllyInDanger(100, 0.30f, false, 0));
        assertTrue(AffinityEvents.isAllyInDanger(60, 0.45f, false, 1));
        assertTrue(AffinityEvents.isAllyInDanger(80, 0.48f, true, 0));
        assertFalse(AffinityEvents.isAllyInDanger(100, 0.45f, false, 0), "无敌怪且未着火且血量未危急不误报");
        assertFalse(AffinityEvents.isAllyInDanger(40, 0.20f, true, 2), "未达亲近阈值(60)不触发自动护友");

        // 敌对（<=-50）：7 格内且持武器触发警戒；空手/距离远/非敌对不触发
        assertTrue(AffinityEvents.isHostileThreat(-50, 5.5, true));
        assertTrue(AffinityEvents.isHostileThreat(-80, 7.0, true));
        assertFalse(AffinityEvents.isHostileThreat(-80, 5.0, false), "敌对玩家空手不触发持武警戒");
        assertFalse(AffinityEvents.isHostileThreat(-80, 8.5, true), "超出 7 格不触发");
        assertFalse(AffinityEvents.isHostileThreat(-20, 3.0, true), "仅反目(-20)未达敌对(-50)不触发");
    }

    @Test
    void affinityApiPassesApiTesterLintCleanly() {
        if (ApiRegistry.function("numen.affinity.status") == null) {
            NumenPlugins.registerHost(numen -> numen.api("affinity",
                    "Your feelings toward your owner and other players.", AffinityApi.class));
        }
        List<ApiTester.Lint> lints = ApiTester.lint().stream()
                .filter(l -> l.where().startsWith("numen.affinity."))
                .toList();
        assertTrue(lints.isEmpty(), "AffinityApi lint issues: " + lints);
    }
}
