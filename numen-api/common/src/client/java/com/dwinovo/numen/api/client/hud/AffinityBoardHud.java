package com.dwinovo.numen.api.client.hud;

import com.dwinovo.numen.api.client.ui.SafeUi;
import com.dwinovo.numen.api.network.payload.AffinityBoardPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.util.List;

/**
 * 游戏内常驻好感度看板 HUD（屏幕右侧紧凑半透明暗玻璃卡片，一眼看清每位在线同伴对自己的好感度、档位、心情与心愿）。
 *
 * <p>联机时每位玩家看到的是同伴对**自己**的独立好感度；隐藏界面（F1）、调试屏（F3）或无在线同伴时自动隐藏，
 * 存在药水效果图标时自动向下避让，不遮挡原版 HUD 与准星。
 */
final class AffinityBoardHud {

    private static final int CARD_WIDTH = 162;
    private static final int MARGIN_RIGHT = 8;
    private static final int PAD_X = 7;
    private static final int HEADER_H = 17;
    private static final int BAR_H = 4;
    private static final int MAX_VISIBLE = 4;

    private static final int BG_CARD = 0xCC11161F;
    private static final int BG_HEADER = 0xDD18202D;
    private static final int BORDER_IDLE = 0x884A5A70;
    private static final int ACCENT_TOP = 0xFFFF6FAE;
    private static final int BAR_BG = 0xFF232B38;
    private static final int BAR_MID_TICK = 0xAAFFFFFF;
    private static final int TEXT_MAIN = 0xFFF3F6FA;
    private static final int TEXT_SUB = 0xFFB5C0D0;
    private static final int TEXT_WISH = 0xFFFFD87A;
    private static final int TEXT_OWNER_STAR = 0xFFFFD166;
    private static final int COLOR_GAIN = 0xFF4CD97B;
    private static final int COLOR_LOSS = 0xFFFF5C6C;

    private AffinityBoardHud() {}

    static void render(GuiGraphics g) {
        SafeUi.run("affinity-board-hud", () -> renderInner(g));
    }

    private static void renderInner(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui || mc.options.renderDebug) {
            return;
        }
        if (!ClientAffinityBoard.visible()) {
            return;
        }
        List<AffinityBoardPayload.Entry> list = ClientAffinityBoard.entries();
        if (list.isEmpty()) {
            return;
        }

        Font font = mc.font;
        int screenW = mc.getWindow().getGuiScaledWidth();
        int x = Math.max(4, screenW - CARD_WIDTH - MARGIN_RIGHT);
        boolean hasEffects = !mc.player.getActiveEffects().isEmpty();
        int y = hasEffects ? 62 : 28;
        long now = System.currentTimeMillis();

        int shown = Math.min(list.size(), MAX_VISIBLE);
        int extra = list.size() - shown;

        // 预计算总高度
        int totalH = HEADER_H + 4;
        int[] rowHeights = new int[shown];
        for (int i = 0; i < shown; i++) {
            boolean hasWish = !list.get(i).topWish().isEmpty();
            rowHeights[i] = hasWish ? 39 : 29;
            totalH += rowHeights[i];
        }
        if (extra > 0) {
            totalH += 13;
        }

        // 外框闪烁判断：任一同伴刚发生好感升降时高亮边框
        int borderColor = BORDER_IDLE;
        for (int i = 0; i < shown; i++) {
            ClientAffinityBoard.Flash f = ClientAffinityBoard.activeFlash(list.get(i).companionUuid(), now);
            if (f != null) {
                borderColor = f.delta() > 0 ? COLOR_GAIN : COLOR_LOSS;
                break;
            }
        }

        // 背景与边框
        g.fill(x, y, x + CARD_WIDTH, y + totalH, BG_CARD);
        g.fill(x, y, x + CARD_WIDTH, y + HEADER_H, BG_HEADER);
        g.fill(x, y, x + CARD_WIDTH, y + 2, ACCENT_TOP);
        drawBorder(g, x, y, CARD_WIDTH, totalH, borderColor);

        // 标题栏
        g.drawString(font, "♥ 同伴好感度", x + PAD_X, y + 5, TEXT_MAIN, true);
        String countText = list.size() + " 位在线";
        int cw = font.width(countText);
        g.drawString(font, countText, x + CARD_WIDTH - PAD_X - cw, y + 5, TEXT_SUB, false);

        int curY = y + HEADER_H + 3;
        int barW = CARD_WIDTH - PAD_X * 2;
        for (int i = 0; i < shown; i++) {
            AffinityBoardPayload.Entry e = list.get(i);
            if (i > 0) {
                g.fill(x + PAD_X, curY - 2, x + CARD_WIDTH - PAD_X, curY - 1, 0x33FFFFFF);
            }
            int tierColor = tierColor(e.tierId(), e.score());
            ClientAffinityBoard.Flash flash = ClientAffinityBoard.activeFlash(e.companionUuid(), now);

            // 第 1 行：名字（左） + 档位分数与变动角标（右）
            String rightBadge = e.tierLabel() + " " + e.score();
            String deltaBadge = flash != null ? ((flash.delta() > 0 ? " +" : " ") + flash.delta()) : "";
            int deltaW = deltaBadge.isEmpty() ? 0 : font.width(deltaBadge);
            int rightW = font.width(rightBadge) + deltaW;

            int nameX = x + PAD_X;
            int maxNameW = Math.max(36, barW - rightW - 6);
            if (e.isOwner()) {
                g.drawString(font, "★", nameX, curY, TEXT_OWNER_STAR, true);
                nameX += font.width("★") + 2;
                maxNameW -= (font.width("★") + 2);
            }
            String shownName = ellipsize(font, e.companionName(), Math.max(24, maxNameW));
            g.drawString(font, shownName, nameX, curY, TEXT_MAIN, true);

            int badgeX = x + CARD_WIDTH - PAD_X - rightW;
            g.drawString(font, rightBadge, badgeX, curY, tierColor, true);
            if (!deltaBadge.isEmpty()) {
                g.drawString(font, deltaBadge, badgeX + font.width(rightBadge), curY,
                        flash.delta() > 0 ? COLOR_GAIN : COLOR_LOSS, true);
            }

            // 第 2 行：彩色好感进度条（-100..100 映射 0..100%，中间 0 刻度线）
            int barY = curY + 11;
            int barX = x + PAD_X;
            g.fill(barX, barY, barX + barW, barY + BAR_H, BAR_BG);
            float ratio = Math.max(0.0f, Math.min(1.0f, (e.score() + 100.0f) / 200.0f));
            int fillW = Math.max(2, Math.round(barW * ratio));
            g.fill(barX, barY, barX + fillW, barY + BAR_H, tierColor);
            int midX = barX + barW / 2;
            g.fill(midX, barY, midX + 1, barY + BAR_H, BAR_MID_TICK);

            // 第 3 行：心情
            int moodY = barY + BAR_H + 3;
            String moodText = "心情: " + (e.mood() == null || e.mood().isBlank() ? "平静" : e.mood());
            g.drawString(font, ellipsize(font, moodText, barW), x + PAD_X, moodY, TEXT_SUB, false);

            // 第 4 行（可选）：未完成心愿
            if (!e.topWish().isEmpty()) {
                int wishY = moodY + 10;
                String suffix = e.pendingWishCount() > 1 ? " (+" + (e.pendingWishCount() - 1) + ")" : "";
                String wishLine = "心愿: " + e.topWish() + suffix;
                g.drawString(font, ellipsize(font, wishLine, barW), x + PAD_X, wishY, TEXT_WISH, false);
            }

            curY += rowHeights[i];
        }

        if (extra > 0) {
            g.drawString(font, "另有 " + extra + " 位在线同伴…", x + PAD_X, curY + 1, TEXT_SUB, false);
        }
    }

    private static void drawBorder(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x, y + h - 1, x + w, y + h, color);
        g.fill(x, y, x + 1, y + h, color);
        g.fill(x + w - 1, y, x + w, y + h, color);
    }

    private static String ellipsize(Font font, String text, int maxWidth) {
        if (text == null) return "";
        if (font.width(text) <= maxWidth) return text;
        String dots = "…";
        int limit = Math.max(0, maxWidth - font.width(dots));
        return font.plainSubstrByWidth(text, limit) + dots;
    }

    static int tierColor(String tierId, int score) {
        if ("soulmate".equals(tierId) || score >= 85) return 0xFFFF6FAE;
        if ("close_friend".equals(tierId) || score >= 60) return 0xFF4CD97B;
        if ("companion".equals(tierId) || score >= 20) return 0xFF5AB4FF;
        if ("distant".equals(tierId) || score >= -19) return 0xFFA5B1C2;
        if ("resentful".equals(tierId) || score >= -49) return 0xFFFF9F43;
        return 0xFFFF4757;
    }
}
