package com.gmail.nossr50.skills.alchemy;

import com.gmail.nossr50.mcMMO;
import com.gmail.nossr50.runnables.skills.AlchemyBrewTask;
import com.gmail.nossr50.util.LogUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import org.bukkit.Location;

public final class Alchemy {
    public static final int INGREDIENT_SLOT = 3;

    public static int catalysisMaxBonusLevel = mcMMO.p.getAdvancedConfig()
            .getCatalysisMaxBonusLevel();
    public static double catalysisMinSpeed = mcMMO.p.getAdvancedConfig().getCatalysisMinSpeed();
    public static double catalysisMaxSpeed = mcMMO.p.getAdvancedConfig().getCatalysisMaxSpeed();

    public static Map<Location, AlchemyBrewTask> brewingStandMap = new ConcurrentHashMap<>();

    private Alchemy() {
    }

    /**
     * Finish active brews, except during Folia shutdown when regions can no longer be accessed.
     */
    public static void finishAllBrews() {
        if (mcMMO.isServerShutdownExecuted() && mcMMO.p.getFoliaLib().isFolia()) {
            // World saving can precede plugin disable. Do not even ask a stand for its location.
            final int count = brewingStandMap.size();
            if (count == 0) {
                return;
            }
            try {
                for (AlchemyBrewTask task : brewingStandMap.values()) {
                    try {
                        task.cancel();
                    } catch (RuntimeException | LinkageError ex) {
                        mcMMO.p.getLogger().log(Level.SEVERE, "Failed to cancel an alchemy timer", ex);
                    }
                }
            } finally {
                brewingStandMap.clear();
            }
            mcMMO.p.getLogger().info("Cleared " + count + " pending alchemy task(s) without updating stands.");
            return;
        }

        LogUtils.debug(mcMMO.p.getLogger(),
                "Completing " + brewingStandMap.size() + " unfinished Alchemy brews.");

        List<AlchemyBrewTask> toFinish = new ArrayList<>(brewingStandMap.values());

        for (AlchemyBrewTask alchemyBrewTask : toFinish) {
            alchemyBrewTask.finishImmediately();
        }
    }
}
