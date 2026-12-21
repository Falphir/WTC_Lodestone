package io.github.falphir.lodestone.neoforge.mixin;

import java.net.SocketAddress;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.mojang.authlib.GameProfile;

import io.github.falphir.lodestone.HubClient;
import io.github.falphir.lodestone.LinkCodes;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.players.PlayerList;
import net.minecraft.server.players.UserBanListEntry;

/**
 * Replaces the kick message a non-whitelisted player gets, so a network that whitelists through the
 * hub can say where to apply instead of vanilla's "You are not white-listed on this server!".
 * <p>
 * This needs a mixin: vanilla returns {@code Component.translatable("multiplayer.disconnect.not_whitelisted")},
 * and a translatable key is resolved on the <em>client</em> from its own language file -- a server-side
 * lang override would never reach it. Swapping in a literal component is the only way a server-only mod
 * can change the text. There is no loader event for this, which is why it lives here and not in common/.
 * <p>
 * Injected at RETURN rather than HEAD so vanilla keeps deciding who may log in: we only rewrite the
 * answer when the reason it gave was the whitelist, leaving bans, ip-bans and server-full alone.
 * <p>
 * The same answer carries the player's link code (see HubClient.linkCode). Online mode has already
 * checked the profile with Mojang by the time this runs, so the code goes to the account's real owner
 * even though they're about to be refused.
 * <p>
 * A network ban gets the network's ban message the same way. Only bans this mod applied (source
 * HubClient.BAN_SOURCE) are rewritten; a ban the server made with /ban keeps vanilla's message.
 * <p>
 * While the hub has the server in maintenance, a login vanilla would have let through is refused with the
 * maintenance message unless the player is an op. Its other refusals keep the handling above.
 */
@Mixin(PlayerList.class)
public class PlayerListMixin {

    private static final String NOT_WHITELISTED = "multiplayer.disconnect.not_whitelisted";
    /** A player ban. IP bans have their own key (banned_ip.reason) and are left alone. */
    private static final String BANNED = "multiplayer.disconnect.banned.reason";

    @Inject(method = "canPlayerLogin", at = @At("RETURN"), cancellable = true)
    private void wtc_lodestone$customLoginMessage(SocketAddress address, GameProfile profile,
            CallbackInfoReturnable<Component> callback) {
        Component reason = callback.getReturnValue();
        // vanilla let them in, but the server is in maintenance and they aren't one of its ops
        String maintenance = HubClient.maintenanceMessage();
        if (reason == null && maintenance != null && !((PlayerList) (Object) this).isOp(profile)) {
            callback.setReturnValue(Component.literal(maintenance));
            return;
        }
        if (reason == null || !(reason.getContents() instanceof TranslatableContents contents)) return;

        if (BANNED.equals(contents.getKey())) {
            UserBanListEntry ban = ((PlayerList) (Object) this).getBans().get(profile);
            if (ban != null && HubClient.BAN_SOURCE.equals(ban.getSource())) {
                callback.setReturnValue(Component.literal(HubClient.banMessage(ban.getReason(), ban.getExpires())));
            }
            return;
        }
        if (!NOT_WHITELISTED.equals(contents.getKey())) return;

        String message = HubClient.whitelistMessage();
        String code = HubClient.linkCode(profile);
        if (code == null) {
            if (!message.isBlank()) callback.setReturnValue(Component.literal(message.replace("{code}", "")));
        } else if (message.isBlank()) {
            callback.setReturnValue(reason.copy().append("\n\n" + LinkCodes.line(code)));
        } else {
            callback.setReturnValue(Component.literal(LinkCodes.withCode(message, code)));
        }
    }
}
