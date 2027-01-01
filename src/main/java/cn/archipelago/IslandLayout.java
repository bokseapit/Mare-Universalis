package cn.archipelago;

import net.minecraft.util.StringRepresentable;

final class IslandLayout {
    static final int SEA_LEVEL=63, PLAZA_Y=65;

    static int town(int dx,int dz,long seed) {
        double phase=(seed&1023)*.00614;
        double ripple=4.1*Math.sin((dx+dz)*.097+phase)+3*Math.cos(dx*.13-phase)+2*Math.sin(dz*.08);
        int floor=40;
        double distance=Math.hypot(dx*1.1,dz+29);
        int beach=Math.max(floor,63+(int)Math.floor((56+((seed>>>11)&15)+ripple-distance)*.5));
        // Blend the rear terrace back into a low grassy ridge. Keep the basin navigable.
        if (dz >= 19) return Math.max(floor, Math.min(beach, PLAZA_Y - (dz - 19)));
        int bank = Math.max(0, Math.max(Math.abs(dx) - 36, -42 - dz));
        int terrace = PLAZA_Y + Math.clamp(-dz - 17, 0, 4);
        if (bank == 0) return terrace;
        // 2.3.0 Step down at most 1 block per horizontal block around town/dock flanks so NPCs never fall into 2-block pits!
        return Math.max(terrace - bank, Math.min(Math.min(80, beach), terrace + bank / 2));
    }

    enum HarborStyle implements StringRepresentable {
        SOUTHERN("southern"), NORTHERN("northern"), NEUTRAL("neutral"), SAKURA("sakura"),
        SAFFRON("saffron"), LAGOON("lagoon"), CORSAIR("corsair"), FOUNDRY("foundry"),
        ASTRAL("astral"), WINDMILL("windmill"), WILD("wild");
        static final StringRepresentable.EnumCodec<HarborStyle> CODEC = StringRepresentable.fromEnum(HarborStyle::values);

        private final String id;

        HarborStyle(String id) {
            this.id = id;
        }

        @Override
        public String getSerializedName() {
            return id;
        }
    }
}


