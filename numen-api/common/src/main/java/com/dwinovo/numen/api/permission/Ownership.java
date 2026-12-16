package com.dwinovo.numen.api.permission;

import com.dwinovo.numen.api.data.ModLanguageData;

import net.minecraft.network.chat.Component;

/**
 * 内置的回答者"归属":默认与普通玩家权限保持一致——不再因方块或实体归属主人而额外弹窗征询,全部交由主人的 {@link com.dwinovo.numen.permission.Settings}
 * (出厂仅 {@code command} 询问,其余动作直接放行)以及服务器的外部领地/保护插件裁决。
 * 保留该回答者与 {@link #NAME} 常量以保持注册与兼容签名不变。
 */
public final class Ownership implements Answerer {

    /** 登记用的名字。 */
    public static final String NAME = "ownership";

    @Override
    public Answer answer(Action action, Facts facts) {
        return Answer.ABSTAIN;
    }
}
