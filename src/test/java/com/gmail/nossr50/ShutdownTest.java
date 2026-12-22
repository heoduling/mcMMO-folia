package com.gmail.nossr50;

import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.gmail.nossr50.config.PersistentDataConfig;
import com.gmail.nossr50.database.DatabaseManager;
import com.gmail.nossr50.listeners.ChunkListener;
import com.gmail.nossr50.party.PartyManager;
import com.gmail.nossr50.skills.alchemy.Alchemy;
import com.gmail.nossr50.util.experience.FormulaManager;
import com.gmail.nossr50.util.player.PendingExperienceManager;
import com.gmail.nossr50.util.player.UserManager;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.event.HandlerList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ShutdownTest extends MMOTestEnvironment {
    private final Map<Field, Object> previous = new HashMap<>();

    private void install(String name, Object replacement) throws ReflectiveOperationException {
        final Field field = mcMMO.class.getDeclaredField(name);
        field.setAccessible(true);
        if (Modifier.isStatic(field.getModifiers())) {
            previous.put(field, field.get(null));
        }
        field.set(mcMMO.p, replacement);
    }

    @AfterEach
    void restore() throws IllegalAccessException {
        for (var field : previous.entrySet()) {
            field.getKey().set(null, field.getValue());
        }
        cleanUpStaticMocks();
    }

    @ParameterizedTest
    @ValueSource(strings = {"block reconciliation", "player save", "pending XP", "alchemy", "party save",
            "XP formula", "block markers", "scheduler cancellation"})
    void shutdownIsolatesFailureAndStillClosesStorage(String stage) throws Exception {
        final Logger logger = mock(Logger.class);
        mockBaseEnvironment(logger);
        final var parties = mock(PartyManager.class);
        final var formulas = mock(FormulaManager.class);
        final var pending = mock(PendingExperienceManager.class);
        final var database = mock(DatabaseManager.class);
        final var listener = mock(ChunkListener.class);
        final var scheduler = foliaLib.getScheduler();
        final var config = mock(PersistentDataConfig.class);
        when(partyConfig.isPartyEnabled()).thenReturn(true);
        when(generalConfig.getBackupsEnabled()).thenReturn(false);
        when(generalConfig.getScoreboardsEnabled()).thenReturn(false);
        install("partyConfig", partyConfig);
        install("generalConfig", generalConfig);
        install("partyManager", parties);
        install("formulaManager", formulas);
        install("chunkListener", listener);
        install("pendingBlockChanges", mcMMO.p.getPendingBlockChanges());
        install("chunkManager", chunkManager);
        install("pendingExperienceManager", pending);
        install("databaseManager", database);
        install("foliaLib", foliaLib);
        doCallRealMethod().when(mcMMO.p).onDisable();
        final var failure = new IllegalStateException(stage);
        try (var alchemy = mockStatic(Alchemy.class);
                var persistence = mockStatic(PersistentDataConfig.class);
                var handlers = mockStatic(HandlerList.class)) {
            persistence.when(PersistentDataConfig::getInstance).thenReturn(config);
            switch (stage) {
                case "block reconciliation" -> doThrow(failure).when(listener).stopReconciliation();
                case "player save" -> mockedUserManager.when(UserManager::saveAll).thenThrow(failure);
                case "pending XP" -> doThrow(failure).when(pending).close();
                case "alchemy" -> alchemy.when(Alchemy::finishAllBrews).thenThrow(failure);
                case "party save" -> doThrow(failure).when(parties).saveParties();
                case "XP formula" -> doThrow(failure).when(formulas).saveFormula();
                case "block markers" -> doThrow(failure).when(chunkManager).closeAll();
                case "scheduler cancellation" -> doThrow(failure).when(scheduler).cancelAllTasks();
                default -> throw new AssertionError(stage);
            }
            mcMMO.p.onDisable();

            verify(logger).log(Level.SEVERE, "mcMMO shutdown stage failed: " + stage, failure);
            mockedUserManager.verify(UserManager::saveAll);
            mockedUserManager.verify(UserManager::clearAll);
            alchemy.verify(Alchemy::finishAllBrews);
            handlers.verify(() -> HandlerList.unregisterAll(mcMMO.p));
            final var sequence = inOrder(pending, parties, formulas, chunkManager, scheduler, database);
            sequence.verify(pending).close();
            sequence.verify(parties).saveParties();
            sequence.verify(formulas).saveFormula();
            sequence.verify(chunkManager).closeAll();
            sequence.verify(scheduler).cancelAllTasks();
            sequence.verify(database).onDisable();
            verify(chunkManager).closeAll();
            verify(database).onDisable();
            if (stage.equals("block markers")) {
                persistence.verifyNoInteractions();
            } else {
                persistence.verify(PersistentDataConfig::getInstance);
            }
        }
    }
}
