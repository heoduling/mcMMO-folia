package com.gmail.nossr50.runnables;

import com.gmail.nossr50.config.WorldBlacklist;
import com.gmail.nossr50.config.experience.ExperienceConfig;
import com.gmail.nossr50.mcMMO;
import com.gmail.nossr50.util.BlockUtils;
import com.gmail.nossr50.util.CancellableRunnable;
import com.gmail.nossr50.util.blockmeta.PendingBlockChanges;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.PistonMoveReaction;
import org.bukkit.event.block.BlockPistonEvent;
import org.jetbrains.annotations.Nullable;

public class StickyPistonTrackerTask extends CancellableRunnable {
    private static final int LINEAR_SEARCH_LIMIT = 12;

    private final BlockFace direction;
    private final Block block;
    private final Block movedBlock;

    /** @deprecated Use {@link #trackMovement} to snapshot the full move before blocks change. */
    @Deprecated
    public StickyPistonTrackerTask(BlockFace direction, Block block, Block movedBlock) {
        this.direction = direction;
        this.block = block;
        this.movedBlock = movedBlock;
    }

    /** Transfers the original placed marker of every block moved by one piston action. */
    public static void trackMovement(final mcMMO plugin, final BlockPistonEvent event, final List<Block> sources) {
        final Block piston = event.getBlock();
        final World world = piston.getWorld();
        if (sources.isEmpty() || WorldBlacklist.isWorldBlacklisted(world)
                || !ExperienceConfig.getInstance().isPistonCheatingPrevented()) {
            return;
        }

        final var scheduler = plugin.getFoliaLib().getScheduler();
        final var tracker = mcMMO.getUserBlockTracker();
        final int count = sources.size();
        final List<Move> affected = new ArrayList<>(2 * Math.min(LINEAR_SEARCH_LIMIT, count));
        // Include broken blocks and arbitrary plugin lists. Bound the linear scan to small events.
        final Map<Block, Move> index = count > LINEAR_SEARCH_LIMIT ? new HashMap<>() : null;
        for (final Block source : sources) {
            if (!BlockUtils.isWithinWorldBounds(source) || !scheduler.isOwnedByCurrentRegion(source)
                    || !isChunkLoaded(source)) {
                continue;
            }

            // A source can also receive an earlier block. Keep that incoming snapshot even for BREAK.
            getOrAddMove(affected, index, source);
            if (source.getPistonMoveReaction() == PistonMoveReaction.BREAK) {
                continue;
            }

            // For a retract that moves blocks, the event already gives the movement direction.
            final Block destination = source.getRelative(event.getDirection());
            if (BlockUtils.isWithinWorldBounds(destination)) {
                final Move target = getOrAddMove(affected, index, destination);
                target.incomingType = source.getType();
                target.placed = tracker.isIneligible(source);
            }
        }

        if (affected.isEmpty()) {
            return;
        }

        final PendingBlockChanges changes = plugin.getPendingBlockChanges();
        final BooleanSupplier succeeds = () -> !event.isCancelled();
        for (Move move : affected) {
            move.ticket = changes.watch(move.block, succeeds);
        }
        // The core places moving-piston placeholders first and resolves them in its block entity ticks.
        try {
            scheduler.runAtLocationLater(piston.getLocation(), task -> {
                if (event.isCancelled() || plugin.getServer().getWorld(world.getUID()) != world
                        || !isChunkLoaded(piston)) {
                    cancelMovement(changes, affected);
                    return;
                }

                for (final Move moved : affected) {
                    final Block block = moved.block;
                    final PendingBlockChanges.Ticket ticket = moved.ticket;
                    if (scheduler.isOwnedByCurrentRegion(block)) {
                        applyMovement(changes, ticket, block, moved);
                    } else if (isChunkLoaded(block)) {
                        try {
                            scheduler.runAtLocation(block.getLocation(), ownerTask -> {
                                if (plugin.getServer().getWorld(world.getUID()) == world) {
                                    applyMovement(changes, ticket, block, moved);
                                } else {
                                    changes.finish(ticket, false);
                                }
                            });
                        } catch (RuntimeException ex) {
                            changes.finish(ticket, false);
                            throw ex;
                        }
                    } else {
                        changes.finish(ticket, false);
                    }
                }
            }, 3);
        } catch (RuntimeException ex) {
            cancelMovement(changes, affected);
            throw ex;
        }
    }

    private static void cancelMovement(PendingBlockChanges changes, List<Move> affected) {
        for (Move move : affected) {
            changes.finish(move.ticket, false);
        }
    }

    private static void applyMovement(PendingBlockChanges changes, PendingBlockChanges.Ticket ticket,
            Block block, Move moved) {
        final boolean loaded = isChunkLoaded(block);
        try {
            if (loaded) {
                changes.settlePlacement(ticket, block, mcMMO.getUserBlockTracker());
                if (changes.mayApply(ticket)) {
                    applyMovement(block, moved);
                }
            }
        } finally {
            changes.finish(ticket, loaded);
        }
    }

    private static void applyMovement(final Block block, final Move moved) {
        if (!isChunkLoaded(block)) {
            return;
        }

        final Material material = block.getType();
        final var tracker = mcMMO.getUserBlockTracker();
        if (moved.incomingType != null && material == moved.incomingType) {
            if (moved.placed) {
                BlockUtils.setUnnaturalBlock(block);
            } else if (tracker.isIneligible(block)) {
                tracker.setEligible(block);
            }
        } else if ((material.isAir() || material == Material.PISTON_HEAD) && tracker.isIneligible(block)) {
            BlockUtils.cleanupBlockMetadata(block);
        }
    }

    private static boolean isChunkLoaded(final Block block) {
        return block.getWorld().isChunkLoaded(block.getX() >> 4, block.getZ() >> 4);
    }

    private static Move getOrAddMove(List<Move> moves, @Nullable Map<Block, Move> index, Block block) {
        if (index != null) {
            final Move found = index.get(block);
            if (found != null) {
                return found;
            }
        } else {
            for (int i = 0; i < moves.size(); i++) {
                final Move found = moves.get(i);
                if (block.equals(found.block)) {
                    return found;
                }
            }
        }
        final Move added = new Move(block);
        moves.add(added);
        if (index != null) {
            index.put(block, added);
        }
        return added;
    }

    // Written only during the initial event, then read by the owning region's callback.
    private static final class Move {
        private final Block block;
        private @Nullable Material incomingType;
        private boolean placed;
        private PendingBlockChanges.Ticket ticket;

        private Move(Block block) {
            this.block = block;
        }
    }

    @Override
    public void run() {
        if (!mcMMO.getUserBlockTracker().isIneligible(movedBlock.getRelative(direction))) {
            return;
        }

        if (!BlockUtils.isPistonPiece(movedBlock.getState())) {
            // The block didn't move
            return;
        }

        // The sticky piston actually pulled the block so move the PlaceStore data
        mcMMO.getUserBlockTracker().setEligible(movedBlock.getRelative(direction));
        BlockUtils.setUnnaturalBlock(movedBlock);
    }
}
