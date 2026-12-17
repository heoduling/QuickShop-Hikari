package com.ghostchu.quickshop.shop;

import com.ghostchu.quickshop.QuickShop;
import com.ghostchu.quickshop.api.event.Phase;
import com.ghostchu.quickshop.api.event.settings.type.ShopOwnerEvent;
import com.ghostchu.quickshop.api.obj.QUser;
import com.ghostchu.quickshop.api.shop.Shop;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Prepare on the shop regions, admit all recipients together, then apply on the shop regions. */
public final class ShopTransfer {
  private final QuickShop plugin;
  private final SimpleShopManager manager;
  private final boolean resetPermissions;

  private record Change(Shop shop, QUser before, QUser after, boolean unlimited) {}

  public record Result(List<QUser> recipients, QUser denied, int available, int needed) {
    static final Result FAILED = new Result(List.of(), null, 0, 0);

    public boolean successful() {
      return !recipients.isEmpty();
    }

    public void notifyFailure(final QUser actor) {
      final QuickShop plugin = QuickShop.getInstance();
      if(denied == null) {
        plugin.text().of(actor, "transfer-failed-some").send();
      } else {
        plugin.text().of(actor, "transfer-limit", denied.getDisplay(), available, needed).send();
      }
    }
  }

  public ShopTransfer(final QuickShop plugin, final boolean resetPermissions) {
    this.plugin = plugin;
    this.manager = (SimpleShopManager)plugin.getShopManager();
    this.resetPermissions = resetPermissions;
  }

  public CompletableFuture<Result> execute(final List<Shop> shops, final List<QUser> owners, final QUser to) {
    final Map<UUID, Integer> unique = new LinkedHashMap<>();
    for(int i = 0; i < shops.size(); i++) {
      unique.putIfAbsent(shops.get(i).getRuntimeRandomUniqueId(), i);
    }
    if(shops.size() != owners.size() || unique.isEmpty() || !manager.quota.beginTransfer(unique.keySet())) {
      return CompletableFuture.completedFuture(Result.FAILED);
    }
    final List<CompletableFuture<Change>> checks = new ArrayList<>();
    for(final int i : unique.values()) {
      final Shop shop = shops.get(i);
      final QUser owner = owners.get(i);
      checks.add(onRegion(shop, ()->prepare(shop, owner, to)));
    }
    return collect(checks).thenCompose(this::admit)
        .whenComplete((result, error)->manager.quota.finishTransfer(unique.keySet()))
        .exceptionally(error->{
          plugin.logger().error("Shop transfer failed", error);
          return Result.FAILED;
        });
  }

  private boolean current(final Shop shop, final QUser owner) {
    return manager.getShopFromRuntimeRandomUniqueId(shop.getRuntimeRandomUniqueId(), true) == shop
        && shop.getOwner().equals(owner);
  }

  private Change prepare(final Shop shop, final QUser owner, final QUser to) {
    if(!current(shop, owner)) return null;
    final ShopOwnerEvent pre = new ShopOwnerEvent(Phase.PRE, shop, owner, to);
    pre.callEvent();
    final ShopOwnerEvent main = pre.clone(Phase.MAIN);
    if(main.callCancellableEvent() || main.updated() == null || !current(shop, owner)) return null;
    return new Change(shop, owner, main.updated(), shop.isUnlimited());
  }

  private CompletableFuture<Result> admit(final List<Change> prepared) {
    if(prepared.contains(null)) return CompletableFuture.completedFuture(Result.FAILED);
    final List<Change> changes = prepared.stream().filter(c->!c.before.equals(c.after)).toList();
    if(changes.isEmpty()) return CompletableFuture.completedFuture(Result.FAILED);

    final boolean includeUnlimited = manager.countsUnlimited();
    final Map<QUser, Set<UUID>> required = new LinkedHashMap<>();
    if(plugin.getRankLimiter().isLimit()) {
      for(final Change change : changes) {
        if(includeUnlimited || !change.unlimited) {
          required.computeIfAbsent(change.after, ignored->new HashSet<>()).add(change.shop.getRuntimeRandomUniqueId());
        }
      }
    }
    final List<QUser> users = List.copyOf(required.keySet());
    return collect(users.stream().map(this::limit).toList()).thenCompose(limits->{
      final List<ShopQuota.Reservation> claims = new ArrayList<>();
      try {
        for(int i = 0; i < users.size(); i++) {
          final QUser user = users.get(i);
          final Set<UUID> ids = required.get(user);
          final int max = limits.get(i);
          final ShopQuota.Reservation claim = manager.quota.reserve(user, ids, max, includeUnlimited);
          if(!claim.accepted()) {
            claims.forEach(ShopQuota.Reservation::close);
            return CompletableFuture.completedFuture(new Result(List.of(), user, Math.max(0, max - claim.used()), ids.size()));
          }
          claims.add(claim);
        }
        final var writes = changes.stream().map(change->onRegion(change.shop, ()->apply(change))).toList();
        return collect(writes).whenComplete((result, error)->claims.forEach(ShopQuota.Reservation::close))
            .thenApply(done->done.contains(false)? Result.FAILED :
                new Result(changes.stream().map(Change::after).toList(), null, 0, 0));
      } catch(final RuntimeException error) {
        claims.forEach(ShopQuota.Reservation::close);
        throw error;
      }
    });
  }

  private boolean apply(final Change change) {
    final Shop shop = change.shop;
    if(!current(shop, change.before) || shop.isUnlimited() != change.unlimited) return false;
    shop.setOwner(change.after);
    if(!shop.getOwner().equals(change.after)) return false;
    if(resetPermissions) shop.resetPermissions();
    new ShopOwnerEvent(Phase.POST, shop, change.before, change.after).callEvent();
    return true;
  }

  private CompletableFuture<Integer> limit(final QUser user) {
    final Player player = user.getBukkitPlayer().orElse(null);
    if(player == null || Bukkit.isOwnedByCurrentRegion(player)) {
      return CompletableFuture.completedFuture(plugin.getRankLimiter().getShopLimit(user));
    }
    final CompletableFuture<Integer> result = new CompletableFuture<>();
    final Runnable retired = ()->result.completeExceptionally(new IllegalStateException("Transfer recipient disconnected"));
    if(player.getScheduler().run(plugin.getJavaPlugin(), task->{
      try {
        result.complete(plugin.getRankLimiter().getShopLimit(user));
      } catch(final Throwable error) {
        result.completeExceptionally(error);
      }
    }, retired) == null) retired.run();
    return result;
  }

  private <T> CompletableFuture<T> onRegion(final Shop shop, final Supplier<T> work) {
    try {
      return CompletableFuture.supplyAsync(work, task->Bukkit.getRegionScheduler()
          .execute(plugin.getJavaPlugin(), shop.bukkitLocation(), task));
    } catch(final RuntimeException error) {
      return CompletableFuture.failedFuture(error);
    }
  }

  private static <T> CompletableFuture<List<T>> collect(final List<CompletableFuture<T>> tasks) {
    // allOf completes only after every region has finished. No tick thread waits for a future.
    return CompletableFuture.allOf(tasks.toArray(CompletableFuture[]::new))
        .thenApply(ignored->tasks.stream().map(CompletableFuture::join).toList());
  }
}
