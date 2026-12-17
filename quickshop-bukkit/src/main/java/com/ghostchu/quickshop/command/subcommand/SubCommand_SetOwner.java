package com.ghostchu.quickshop.command.subcommand;

import com.ghostchu.quickshop.QuickShop;
import com.ghostchu.quickshop.api.command.CommandHandler;
import com.ghostchu.quickshop.api.command.CommandParser;
import com.ghostchu.quickshop.api.obj.QUser;
import com.ghostchu.quickshop.shop.ShopTransfer;
import com.ghostchu.quickshop.api.shop.Shop;
import com.ghostchu.quickshop.api.shop.permission.BuiltInShopPermission;
import com.ghostchu.quickshop.obj.QUserImpl;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;

import static com.ghostchu.quickshop.util.Util.getPlayerList;

public class SubCommand_SetOwner implements CommandHandler<Player> {

  private final QuickShop plugin;

  public SubCommand_SetOwner(final QuickShop plugin) {

    this.plugin = plugin;
  }

  @Override
  public void onCommand(@NotNull final Player sender, @NotNull final String commandLabel, @NotNull final CommandParser parser) {

    if(parser.getArgs().isEmpty()) {
      plugin.text().of(sender, "command.no-owner-given").send();
      return;
    }
    final Shop shop = getLookingShop(sender);

    if(shop == null) {
      plugin.text().of(sender, "not-looking-at-shop").send();
      return;
    }

    if(!shop.playerAuthorize(sender.getUniqueId(), BuiltInShopPermission.OWNERSHIP_TRANSFER)
       && !plugin.perm().hasPermission(sender, "quickshop.other.setowner")) {
      plugin.text().of(sender, "no-permission").send();
      return;
    }
    final QUser actor = QUserImpl.createFullFilled(sender);
    final QUser previous = shop.getOwner();
    QUserImpl.createAsync(plugin.getPlayerFinder(), parser.getArgs().getFirst())
            .thenAccept(newShopOwner->{
              if(newShopOwner == null) {
                plugin.text().of(sender, "unknown-player").send();
                return;
              }

              new ShopTransfer(plugin, false).execute(List.of(shop), List.of(previous), newShopOwner)
                  .thenAccept(result->{
                    if(result.successful()) {
                      plugin.text().of(actor, "command.new-owner", result.recipients().getFirst().getDisplay()).send();
                    } else {
                      result.notifyFailure(actor);
                    }
                  });
            })
            .exceptionally(throwable->{
              plugin.text().of(sender, "internal-error", throwable.getMessage()).send();
              return null;
            });

  }

  @NotNull
  @Override
  public List<String> onTabComplete(
          @NotNull final Player sender, @NotNull final String commandLabel, @NotNull final CommandParser parser) {

    return parser.getArgs().size() <= 1? getPlayerList(sender) : Collections.emptyList();
  }

}
