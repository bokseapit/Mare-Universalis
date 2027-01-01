package cn.archipelago;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import cn.archipelago.IslandLayout.HarborStyle;

final class Reputation {
    private static final int FIELD_DAILY_LIMIT = 3;
    private static final int CORP_DAILY_LIMIT = 4;
    static final int MYSTIC_SLOT_STEP = 65;

    private Reputation() {}

    static int soldierCapacity(int reputation) {
        return reputation >= 360 ? 58 : reputation >= 120 ? 30 : 14;
    }

    static int soldierRequirement(int tier) {
        return switch (tier) {
            case 1, 2 -> 0;
            case 3 -> 35;
            case 4 -> 95;
            default -> 220;
        };
    }

    static int mysticRequirement(int rank, int affection) {
        int base = rank >= 2 ? 120 : 40;
        return affection >= 60 ? (base * 3 + 4) / 5 : base;
    }

    static int nationRequirement(HarborStyle style) {
        return switch (style) {
            case SAKURA, SOUTHERN, WINDMILL, FOUNDRY -> 50;
            case NORTHERN -> 60;
            case NEUTRAL -> 30;
            case CORSAIR -> 70;
            default -> 40;
        };
    }

    /** Daily-capped reputation grant for silver-based guild sponsorships / commercial charters. */
    static int corporate(ServerLevel level, CompoundTag hero, int requested) {
        if (requested <= 0) return 0;
        long day = Campaign.day(level);
        int earned = hero.getLong("corpRepDay") == day ? hero.getInt("corpRepEarned") : 0;
        int grant = Math.min(requested, Math.max(0, CORP_DAILY_LIMIT - earned));
        if (grant > 0) {
            hero.putLong("corpRepDay", day);
            hero.putInt("corpRepEarned", earned + grant);
            Campaign.inc(hero, "rep", grant);
        }
        return grant;
    }

    static int combat(ServerLevel level, CompoundTag hero, int requested, boolean boss) {
        if (requested <= 0) return 0;
        if (boss) {
            Campaign.inc(hero, "rep", requested);
            return requested;
        }
        long day = Campaign.day(level);
        int earned = hero.getLong("fieldRepDay") == day ? hero.getInt("fieldRepEarned") : 0;
        int grant = Math.min(requested, Math.max(0, FIELD_DAILY_LIMIT - earned));
        if (grant > 0) {
            hero.putLong("fieldRepDay", day);
            hero.putInt("fieldRepEarned", earned + grant);
            Campaign.inc(hero, "rep", grant);
        }
        return grant;
    }
}
