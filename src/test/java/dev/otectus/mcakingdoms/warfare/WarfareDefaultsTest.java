package dev.otectus.mcakingdoms.warfare;

import net.neoforged.neoforge.common.ModConfigSpec;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WarfareDefaultsTest {
    @Test void everyR3BooleanDefaultsEnabledIncludingFutureSwitches() throws Exception {
        int checked=0;
        for(var field:WarfareConfig.class.getDeclaredFields())if(field.getType()==ModConfigSpec.BooleanValue.class){
            var value=(ModConfigSpec.BooleanValue)field.get(null);
            assertEquals(Boolean.TRUE,value.getDefault(),field.getName());checked++;
        }
        assertTrue(checked>=7);
    }
}
