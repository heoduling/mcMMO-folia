package com.gmail.nossr50.skills.alchemy;

import static java.util.logging.Logger.getLogger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.gmail.nossr50.MMOTestEnvironment;
import com.gmail.nossr50.mcMMO;
import com.gmail.nossr50.runnables.skills.AlchemyBrewCheckTask;
import com.gmail.nossr50.runnables.skills.AlchemyBrewTask;
import com.gmail.nossr50.util.ContainerMetadataUtils;
import com.tcoded.folialib.wrapper.task.WrappedTask;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.block.BrewingStand;
import org.bukkit.inventory.BrewerInventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Folia shutdown must not touch retired regions. Other platforms retain immediate completion. */
class AlchemyTest extends MMOTestEnvironment {
    private static final Logger logger = getLogger(AlchemyTest.class.getName());

    @BeforeEach
    void setUp() {
        mockBaseEnvironment(logger);
    }

    @AfterEach
    void tearDown() {
        Alchemy.brewingStandMap.clear();
        cleanUpStaticMocks();
    }

    @Test
    void foliaShutdownCancelsEveryBrewWithoutReadingLocationOrFinishing() {
        when(mcMMO.isServerShutdownExecuted()).thenReturn(true);
        when(foliaLib.isFolia()).thenReturn(true);
        final var first = mock(AlchemyBrewTask.class);
        final var second = mock(AlchemyBrewTask.class);
        Alchemy.brewingStandMap.put(mock(Location.class), first);
        Alchemy.brewingStandMap.put(mock(Location.class), second);

        Alchemy.finishAllBrews();
        Alchemy.finishAllBrews();

        verify(first).cancel();
        verify(second).cancel();
        verifyNoMoreInteractions(first, second);
        assertThat(Alchemy.brewingStandMap).isEmpty();
    }

    @Test
    void oneFailedTimerCancellationDoesNotKeepOtherStandsAlive() {
        when(mcMMO.isServerShutdownExecuted()).thenReturn(true);
        when(foliaLib.isFolia()).thenReturn(true);
        final var failed = mock(AlchemyBrewTask.class);
        final var other = mock(AlchemyBrewTask.class);
        final var failure = new IllegalStateException("timer unavailable");
        final Logger testLogger = mock(Logger.class);
        when(mcMMO.p.getLogger()).thenReturn(testLogger);
        doThrow(failure).when(failed).cancel();
        Alchemy.brewingStandMap.put(mock(Location.class), failed);
        Alchemy.brewingStandMap.put(mock(Location.class), other);

        Alchemy.finishAllBrews();

        verify(testLogger).log(java.util.logging.Level.SEVERE, "Failed to cancel an alchemy timer", failure);
        verify(other).cancel();
        assertThat(Alchemy.brewingStandMap).isEmpty();
    }

    @Test
    void shutdownCancelsLocationTimerAndIgnoresLateChecks() {
        final BrewingStand stand = mock(BrewingStand.class);
        final BrewerInventory inventory = mock(BrewerInventory.class);
        final Location location = new Location(world, 1, 64, 2);
        final WrappedTask timer = mock(WrappedTask.class);
        when(stand.getLocation()).thenReturn(location);
        when(stand.getInventory()).thenReturn(inventory);
        when(inventory.getContents()).thenReturn(new ItemStack[5]);
        when(foliaLib.isFolia()).thenReturn(true);
        final var scheduler = foliaLib.getScheduler();
        when(scheduler.runAtLocationTimer(eq(location), any(Runnable.class), eq(1L), eq(1L))).thenReturn(timer);
        final var check = new AlchemyBrewCheckTask(stand);
        try (var ignored = mockStatic(ContainerMetadataUtils.class)) {
            final var task = new AlchemyBrewTask(stand);
            assertThat(Alchemy.brewingStandMap.get(location)).isSameAs(task);
            clearInvocations(stand, inventory, scheduler);
            when(mcMMO.isServerShutdownExecuted()).thenReturn(true);

            Alchemy.finishAllBrews();
            AlchemyPotionBrewer.scheduleCheck(stand);
            check.run();
            task.run();
            verify(timer).cancel();
            verifyNoInteractions(stand, inventory, scheduler);
            assertThat(Alchemy.brewingStandMap).isEmpty();
        }
    }

    @Test
    void finishAllBrewsShouldFinishEveryTrackedBrew() {
        when(mcMMO.isServerShutdownExecuted()).thenReturn(true);
        when(foliaLib.isFolia()).thenReturn(false);
        // Given - two brewing stands with active brew tasks
        final AlchemyBrewTask firstBrew = mock(AlchemyBrewTask.class);
        final AlchemyBrewTask secondBrew = mock(AlchemyBrewTask.class);
        Alchemy.brewingStandMap.put(mock(Location.class), firstBrew);
        Alchemy.brewingStandMap.put(mock(Location.class), secondBrew);

        // When - all brews are finished (plugin disable)
        Alchemy.finishAllBrews();

        // Then - each tracked brew is finished immediately
        verify(firstBrew).finishImmediately();
        verify(secondBrew).finishImmediately();
    }

    @Test
    void finishAllBrewsWithNoTrackedBrewsShouldBeANoOp() {
        // Given - no active brews
        // When - all brews are finished
        Alchemy.finishAllBrews();

        // Then - the tracking map stays empty and nothing blows up
        assertThat(Alchemy.brewingStandMap).isEmpty();
    }
}
