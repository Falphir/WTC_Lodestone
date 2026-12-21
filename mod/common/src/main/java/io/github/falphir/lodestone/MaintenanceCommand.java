package io.github.falphir.lodestone;

import java.util.List;

import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * {@code /maintenance}: this server's maintenance from in game, for ops of level 3 (vanilla's level for /kick
 * and /ban). It only asks the hub, which does the rest exactly as when it's started from the dashboard; with no
 * hub, nothing changes. Only this server's own: network maintenance stays on the dashboard.
 * <ul>
 *   <li>{@code /maintenance}: whether it's on or coming</li>
 *   <li>{@code /maintenance start [now|30s|5m|2h] [message]}: now, or after a countdown in chat</li>
 *   <li>{@code /maintenance end}: ends it, or cancels it before it starts</li>
 * </ul>
 */
public final class MaintenanceCommand {

    private MaintenanceCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("maintenance")
                .requires(source -> source.hasPermission(3))
                .executes(MaintenanceCommand::status)
                .then(Commands.literal("start")
                        .executes(context -> start(context, "now", null))
                        .then(Commands.argument("when", StringArgumentType.word())
                                // type a number, then pick its unit: "7" offers 7s, 7m and 7h
                                .suggests((context, builder) -> {
                                    String typed = builder.getRemaining();
                                    return SharedSuggestionProvider.suggest(typed.matches("\\d+")
                                            ? List.of(typed + "s", typed + "m", typed + "h") : List.of("now"), builder);
                                })
                                .executes(context -> start(context, StringArgumentType.getString(context, "when"), null))
                                .then(Commands.argument("message", StringArgumentType.greedyString())
                                        .executes(context -> start(context, StringArgumentType.getString(context, "when"),
                                                StringArgumentType.getString(context, "message"))))))
                .then(Commands.literal("end").executes(MaintenanceCommand::end)));
    }

    private static int status(CommandContext<CommandSourceStack> context) {
        long startsIn = HubClient.maintenanceStartsInSeconds();
        String text = HubClient.maintenanceMessage() != null ? "This server is in maintenance. Only ops can join."
                : startsIn >= 0 ? "This server goes into maintenance in " + HubClient.span(startsIn) + "."
                : "This server isn't in maintenance.";
        context.getSource().sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int start(CommandContext<CommandSourceStack> context, String when, String message) {
        Long seconds = MaintenanceTimes.parse(when);
        if (seconds == null) {
            context.getSource().sendFailure(Component.literal("Use a time like 30s, 5m or 2h (up to 48h), or now."));
            return 0;
        }
        JsonObject body = new JsonObject();
        body.addProperty("startsInSeconds", seconds);
        if (message != null) body.addProperty("message", message);
        send(context.getSource(), "PUT", body, seconds == 0 ? "Maintenance started." : "Maintenance scheduled.");
        return 1;
    }

    private static int end(CommandContext<CommandSourceStack> context) {
        boolean coming = HubClient.maintenanceMessage() == null && HubClient.maintenanceStartsInSeconds() >= 0;
        send(context.getSource(), "DELETE", null, coming ? "Maintenance cancelled." : "Maintenance ended.");
        return 1;
    }

    /** Asks the hub, then tells whoever ran it, on the server thread. */
    private static void send(CommandSourceStack source, String method, JsonObject body, String done) {
        HubClient.commandMaintenance(method, body, who(source)).thenAccept(error -> source.getServer().execute(() -> {
            if (error != null) {
                source.sendFailure(Component.literal(error));
            } else if (method.equals("DELETE") && HubClient.maintenanceMessage() != null) {
                source.sendSuccess(() -> Component.literal(
                        "§aMaintenance ended. §7Network maintenance is still on; end it from the dashboard."), false);
            } else {
                source.sendSuccess(() -> Component.literal("§a" + done), false);
            }
        }));
    }

    /** For the hub's history: "name (uuid)" as the bot does for Discord, or the console. */
    private static String who(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer player
                ? player.getGameProfile().getName() + " (" + player.getUUID() + ")"
                : "the server console";
    }
}
