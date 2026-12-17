package com.ghostchu.quickshop.shop;

import com.ghostchu.quickshop.api.obj.QUser;
import com.ghostchu.quickshop.api.shop.Shop;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Reservations bridge the gap between admission and publication in the live shop index. */
final class ShopQuota {
  private final Function<QUser, List<Shop>> lookup;
  private final Set<UUID> transferring = new HashSet<>();
  private final Map<Object, Set<UUID>> pending = new HashMap<>();

  ShopQuota(final Function<QUser, List<Shop>> lookup) {
    this.lookup = lookup;
  }

  // QUser is mutable. Match QUserImpl equality without retaining it as a map key.
  private static Object key(final QUser owner) {
    return owner.isRealPlayer()? owner.getUniqueId() : owner.getUsername();
  }

  private int count(final QUser owner, final boolean includeUnlimited, final Set<UUID> reserved) {
    int count = reserved.size();
    for(final Shop shop : lookup.apply(owner)) {
      if((includeUnlimited || !shop.isUnlimited()) && !reserved.contains(shop.getRuntimeRandomUniqueId())) count++;
    }
    return count;
  }

  int used(final QUser owner, final boolean includeUnlimited) {
    final Set<UUID> reserved;
    synchronized(pending) {
      reserved = Set.copyOf(pending.getOrDefault(key(owner), Set.of()));
    }
    return count(owner, includeUnlimited, reserved);
  }

  Reservation reserve(final QUser owner, final Set<UUID> ids, final int max, final boolean includeUnlimited) {
    final Object key = key(owner);
    final Set<UUID> earlier;
    final Reservation claim = new Reservation(key, Set.copyOf(ids));
    // Publish first. A concurrent caller must see either our claim or the committed shop.
    // Only protect the pending IDs. Never run events, scan shops or wait on regions under the lock.
    synchronized(pending) {
      final Set<UUID> active = pending.computeIfAbsent(key, ignored->new HashSet<>());
      earlier = Set.copyOf(active);
      if(!Collections.disjoint(active, ids)) return new Reservation(key, Set.of());
      active.addAll(ids);
    }
    try {
      claim.used = count(owner, includeUnlimited, earlier);
      claim.accepted = (long)claim.used + ids.size() <= max;
      return claim;
    } finally {
      if(!claim.accepted) claim.close();
    }
  }

  // Prevent overlapping batches from assigning the same shop to different players.
  synchronized boolean beginTransfer(final Set<UUID> ids) {
    if(!Collections.disjoint(transferring, ids)) return false;
    transferring.addAll(ids);
    return true;
  }

  synchronized void finishTransfer(final Set<UUID> ids) {
    transferring.removeAll(ids);
  }

  synchronized void clear() {
    transferring.clear();
    synchronized(pending) {
      pending.clear();
    }
  }

  final class Reservation implements AutoCloseable {
    private final Object owner;
    private final Set<UUID> ids;
    private boolean closed;
    private boolean accepted;
    private int used;

    private Reservation(final Object owner, final Set<UUID> ids) {
      this.owner = owner;
      this.ids = ids;
    }

    boolean accepted() { return accepted; }
    int used() { return used; }

    @Override public void close() {
      synchronized(pending) {
        if(closed || ids.isEmpty()) return;
        closed = true;
        final Set<UUID> active = pending.get(owner);
        if(active == null) return;
        active.removeAll(ids);
        if(active.isEmpty()) pending.remove(owner);
      }
    }
  }
}
