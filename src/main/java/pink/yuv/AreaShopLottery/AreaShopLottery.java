package pink.yuv.AreaShopLottery;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import me.wiefferink.areashop.events.ask.RentingRegionEvent;
import me.wiefferink.areashop.events.ask.UnrentingRegionEvent;
import me.wiefferink.areashop.events.notify.UpdateRegionEvent;
import me.wiefferink.areashop.features.signs.RegionSign;
import me.wiefferink.areashop.regions.GeneralRegion;
import me.wiefferink.areashop.regions.RentRegion;
import me.wiefferink.areashop.tools.Utils;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.*;

// represents a ticket that a player is holding inside a regions lottery
final class RegionLotteryTicket {
    UUID playerId;

    RegionLotteryTicket(UUID playerId) {
        this.playerId = playerId;
    }
}

// represents a lottery that has started for a region
class RegionLottery {
    Map<UUID, RegionLotteryTicket> tickets = new HashMap<>();
    String regionName;
    boolean selectingWinner;

    RegionLottery(RentRegion region) {
        this.regionName = region.getName();
    }
}


class AsLotteryCommand {
    // TODO: autocomplete
    public static LiteralCommandNode<CommandSourceStack> createCommand() {
        return Commands.literal("aslottery")
                .requires(sender -> sender.getSender().hasPermission("areashoplottery.aslottery"))
                .requires(sender -> sender.getExecutor() instanceof Player)
                .executes(AsLotteryCommand::runCommand)
                .then(Commands.argument("region", StringArgumentType.string()))
                    .executes(AsLotteryCommand::runCommand)
                .build();
    }

    public static int runCommand(CommandContext<CommandSourceStack> ctx) {
        CommandSender sender = ctx.getSource().getSender();
        Entity executor = ctx.getSource().getExecutor();
        if (!(executor instanceof Player player)) {
            sender.sendMessage(Component.translatable("only_player_command"));
            return Command.SINGLE_SUCCESS;
        }

        RentRegion region = null;
        String regionName = null;
        try {
            regionName = ctx.getArgument("region", String.class);
        } catch(IllegalArgumentException ignored) {}

        if(regionName != null) {
            // TODO: lookup region
        } else {
            List<RentRegion> regions = Utils.getImportantRentRegions(player.getLocation());
            if(regions.isEmpty()) {
                sender.sendMessage(Component.translatable("no_region_found"));
                return Command.SINGLE_SUCCESS;
            }
            if(regions.size() > 1) {
                sender.sendMessage(Component.translatable("multiple_regions_found"));
                return Command.SINGLE_SUCCESS;
            }
            region = regions.getFirst();
        }

        if(region == null) {
            sender.sendMessage(Component.translatable("region_not_found"));
            return Command.SINGLE_SUCCESS;
        }

        AreaShopLottery lotteryPlugin = AreaShopLottery.getInstance();
        lotteryPlugin.addPlayerToLottery(region, player);
        return Command.SINGLE_SUCCESS;
    }
}


public final class AreaShopLottery extends JavaPlugin implements Listener {
    private static AreaShopLottery instance = null;
    public static AreaShopLottery getInstance() {
        return AreaShopLottery.instance;
    }

    // TODO: configurable
    private long lotteryStartTimeMs = 300 * 1000;
    private double maxSignDistance = 20;

    Map<String, RegionLottery> lotteries = new HashMap<>();

    @Override
    public void onEnable() {
        AreaShopLottery.instance = this;
        this.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, commands -> {
            commands.registrar().register(AsLotteryCommand.createCommand());
        });
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        // Plugin shutdown logic
    }

    // sends a message to all players in the lottery
    private void announceLottery(RegionLottery lottery, Component message) {
        lottery.tickets.forEach((uuid, ticket) -> {
            Player player = this.getServer().getPlayer(uuid);
            if(player == null) return;
            player.sendMessage(message);
        });
    }

    // sends a message to all players in the lottery, except the target player who gets a special message
    private void announceLotteryPlayer(RegionLottery lottery, Component message, Player target, Component targetMessage) {
        lottery.tickets.forEach((uuid, ticket) -> {
            Player player = this.getServer().getPlayer(uuid);
            if(player == null) return;
            if(player == target) {
                player.sendMessage(targetMessage);
            } else {
                player.sendMessage(message);
            }
        });
    }

    // gets or creates a lottery for this region
    // 1. checks if the region is rented
    // 2. checks the player doesnt own the region
    // 3. checks it is close to expiry
    // 4. adds the player
    // 5. announce the player being added
    public void addPlayerToLottery(@NotNull RentRegion region, Player player) {
        // don't start a lottery if the region is available
        if(!region.isRented()) {
            player.sendMessage(Component.translatable("region_not_rented", Component.text(region.getName())));
            return;
        }

        if(region.getRenter().equals(player.getUniqueId())) {
            player.sendMessage(Component.translatable("lottery_own_region"));
            return;
        }

        // only allow starting within (default 5 minutes) of expiry
        long now = Calendar.getInstance().getTimeInMillis();
        boolean isExpiring = now + this.lotteryStartTimeMs > region.getRentedUntil();
        if(!isExpiring) {
            player.sendMessage(Component.translatable("region_not_expiring", Component.text(region.getName())));
            return;
        }

        // get or create lottery
        RegionLottery lottery = lotteries.get(region.getName());
        if(lottery == null) {
            lottery = new RegionLottery(region);
            lotteries.put(region.getName(), lottery);
        }

        // add player to the
        UUID playerId = player.getUniqueId();
        boolean isNew = lottery.tickets.get(playerId) == null;
        if(!isNew) {
            player.sendMessage(Component.translatable("already_entered_lottery", Component.text(region.getName())));
            return;
        }
        lottery.tickets.put(playerId, new RegionLotteryTicket(playerId));
        this.announceLotteryPlayer(lottery,
                Component.translatable("self_entered_lottery",
                        Component.text(region.getName()),
                        Component.text(lottery.tickets.size()),
                        Component.text(player.getName())
                ),
                player,
                Component.translatable("player_entered_lottery",
                        Component.text(region.getName()),
                        Component.text(lottery.tickets.size())
                )
        );
    }

    /*
     * validate if a player is eligible for the region lottery
     * 1. check that the player is still on the server
     * 2. check that the player is in the world of the region
     * 3. check that the player is inside (or at-least around) the region
     * 4. put it in the list of valid tickets to shuffle later
     * */
    private boolean validateTicket(RentRegion region, List<RegionSign> regionSigns, Player player) {
        // get region cube
        Vector maxPoint = region.getMaximumPoint();
        Vector minPoint = region.getMinimumPoint();

        if(player.getWorld() != region.getWorld()) {
            return false; // not in the same world
        }

        Vector playerPos = player.getLocation().toVector();
        boolean isInRegion = playerPos.isInAABB(minPoint, maxPoint);
        if(isInRegion) {
            return true; // is inside the region
        }

        // if is in range of sign, count that as in region
        for (RegionSign regionSign : regionSigns) {
            Vector signPosition = regionSign.getLocation().toVector();
            if(signPosition.distance(playerPos) < this.maxSignDistance) {
                return true;
            }
        }
        return false;
    }

    // runs the lottery for the region
    // 1. gets the regions signs
    // 2. filter tickets to only valid, notify players who are not valid anymore
    // 3. shuffle the tickets
    // 4. try each player for the new renter, if they cant rent it the next one is picked
    // 5. announce the winner
    private void runLottery(@NotNull RegionLottery lottery, @NotNull RentRegion region) {
        ArrayList<RegionSign> regionSigns = new ArrayList<>();
        for (RegionSign sign : region.getSignsFeature().signManager().allSigns()) {
            if(sign.getRegion() == region) {
                regionSigns.add(sign);
            }
        }

        ArrayList<RegionLotteryTicket> validTickets = new ArrayList<>();
        lottery.tickets.forEach((uuid, ticket) -> {
            Player player = this.getServer().getPlayer(ticket.playerId);
            if(player == null) {
                return; // player left
            }

            if(this.validateTicket(region, regionSigns, player)) {
                validTickets.add(ticket);
            } else {
                player.sendMessage(Component.translatable("out_of_range_for_lottery",
                        Component.text(region.getName()))
                );
            }
        });

        // randomize the order of who gets picked
        Collections.shuffle(validTickets);

        // try renting the region as each player in random order
        // the first who it succeeds for (has money) gets the region
        lottery.selectingWinner = true;
        for(RegionLotteryTicket ticket : validTickets) {
            Player player = this.getServer().getPlayer(ticket.playerId);
            if (player == null) {
                continue;
            }
            boolean success = region.rent(player);
            if (success) {
                String winnerName = player.getName();
                announceLotteryPlayer(lottery,
                        Component.translatable("lottery_winner_chosen",
                                Component.text(lottery.regionName),
                                Component.text(lottery.tickets.size()),
                                Component.text(winnerName)
                        ),
                        player,
                        Component.translatable("player_lottery_won",
                                Component.text(lottery.regionName),
                                Component.text(lottery.tickets.size())
                        )
                );
                return;
            }
        }
        this.announceLottery(lottery,
                Component.translatable("no_winner_found",
                        Component.text(region.getName())
                )
        );
    }

    // when the lottery is extended and there is a lottery running, cancel the lottery
    // otherwise deny the renting,
    // unless the lottery itself is currently selecting the new renter
    @EventHandler
    public void onRentingRegion(@NotNull RentingRegionEvent event) {
        RentRegion region = event.getRegion();
        RegionLottery lottery = lotteries.get(region.getName());
        if(lottery == null) {
            return; // no lottery running so don't do anything
        }

        // if the renter extends during the lottery, cancel the lottery
        if(event.isExtending()) {
            lotteries.remove(region.getName());
            this.announceLottery(lottery,
                    Component.translatable("region_extended_lottery_cancelled",
                            Component.text(region.getName())
                    )
            );
            return;
        }
        if(lottery.selectingWinner) return; // let the winner rent go through
        event.cancel("lottery running");
    }

    // when the region is unrenting while the lottery is running, cancel the lottery
    // unless it has expired then continue the lottery
    @EventHandler
    public void onUnrentingRegion(@NotNull UnrentingRegionEvent event) {
        RentRegion region = event.getRegion();
        RegionLottery lottery = lotteries.get(region.getName());
        if(lottery == null) {
            return; // no lottery so don't do anything
        }

        long now = Calendar.getInstance().getTimeInMillis();
        boolean isExpired = now > region.getRentedUntil();

        // if the region was unrented manually, cancel the lottery
        if(!isExpired) {
            lotteries.remove(region.getName());
            announceLottery(lottery,
                    Component.translatable("region_unrented_lottery_cancelled",
                            Component.text(region.getName())
                    )
            );
        }
    }

    // handles when the region is updated
    // when the region updates to have no renter while having a lottery
    // this means it has expired, the lottery then picks the new renter
    @EventHandler
    public void onUpdateRegion(@NotNull UpdateRegionEvent event) {
        GeneralRegion generalRegion = event.getRegion();
        if(!(generalRegion instanceof RentRegion region)) {
            return;
        }
        // if the region has a renter, it hasn't expired
        // so don't need to do anything here
        if(region.getRenter() != null) return;

        // get running lottery for this region
        RegionLottery lottery = lotteries.get(region.getName());
        if(lottery == null) {
            return; // no lottery, dont do anything
        }
        // remove the lottery because the region became unrented (expired)
        lotteries.remove(region.getName());

        // run the lottery
        runLottery(lottery, region);
    }
}
