package com.ghostchu.quickshop.shop;

import com.ghostchu.quickshop.api.QuickShopAPI;
import com.ghostchu.quickshop.api.obj.QUser;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeAll;
import com.ghostchu.quickshop.api.shop.Shop;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ShopQuotaTest {
  @BeforeAll static void initializeShop() throws Exception {
    Plugin plugin = mock(Plugin.class);
    when(plugin.getName()).thenReturn("QuickShop");
    try(var api = mockStatic(QuickShopAPI.class)) {
      api.when(QuickShopAPI::getPluginInstance).thenReturn(plugin);
      Class.forName(Shop.class.getName());
    }
  }

  private final UUID id = UUID.randomUUID();
  private final QUser receiver = user(id);

  private static QUser user(UUID uuid) {
    var q = mock(QUser.class);
    when(q.isRealPlayer()).thenReturn(true);
    when(q.getUniqueId()).thenReturn(uuid);
    return q;
  }

  private static Shop shop(UUID id, boolean unlimited) {
    var shop = mock(Shop.class);
    when(shop.getRuntimeRandomUniqueId()).thenReturn(id);
    when(shop.isUnlimited()).thenReturn(unlimited);
    return shop;
  }

  @Test void oneSlotCannotBeUsedByConcurrentCreateAndTransfer() throws Exception {
    var sameAccount = user(id);
    var barrier = new CyclicBarrier(2);
    var quota = new ShopQuota(owner->{
      try {
        barrier.await(5, TimeUnit.SECONDS);
      } catch(Exception e) {
        throw new AssertionError(e);
      }
      return List.of();
    });
    try(var pool = Executors.newFixedThreadPool(2)) {
      for(int i = 0; i < 100; i++) {
        var create = pool.submit(()->quota.reserve(receiver, Set.of(UUID.randomUUID()), 1, false));
        var transfer = pool.submit(()->quota.reserve(sameAccount, Set.of(UUID.randomUUID()), 1, false));
        try(var first = create.get(10, TimeUnit.SECONDS); var second = transfer.get(10, TimeUnit.SECONDS)) {
          assertNotEquals(first.accepted(), second.accepted());
        }
      }
    }
  }

  @Test void rejectsWholeBatchAndFreesSlotsOnCancellation() {
    var quota = new ShopQuota(owner->List.of());
    assertFalse(quota.reserve(receiver, Set.of(UUID.randomUUID(), UUID.randomUUID()), 1, false).accepted());
    assertEquals(0, quota.used(receiver, false));
    var claim = quota.reserve(receiver, Set.of(UUID.randomUUID()), 1, false);
    assertTrue(claim.accepted());
    assertEquals(1, quota.used(receiver, false));
    assertEquals(0, quota.used(user(UUID.randomUUID()), false));
    claim.close();
    assertEquals(0, quota.used(receiver, false));
  }

  @Test void inFlightShopsAreCountedExactlyOnceAcrossPublicationAndRemoval() {
    var live = new ArrayList<Shop>();
    var quota = new ShopQuota(owner->live);
    var first = UUID.randomUUID();
    try(var claim = quota.reserve(receiver, Set.of(first), 2, false)) {
      assertTrue(claim.accepted());
      live.add(shop(first, false));
      assertEquals(1, quota.used(receiver, false));
      try(var second = quota.reserve(receiver, Set.of(UUID.randomUUID()), 2, false)) {
        assertTrue(second.accepted());
        assertEquals(2, quota.used(receiver, false));
      }
    }
    assertEquals(1, quota.used(receiver, false));
    live.clear();
    assertEquals(0, quota.used(receiver, false));
  }

  @Test void overlappingBatchesCannotSplitOwnership() {
    var quota = new ShopQuota(owner->List.of());
    var first = UUID.randomUUID();
    var second = UUID.randomUUID();
    assertTrue(quota.beginTransfer(Set.of(first)));
    assertFalse(quota.beginTransfer(Set.of(first, second)));
    assertTrue(quota.beginTransfer(Set.of(second)));
    quota.finishTransfer(Set.of(first));
    quota.finishTransfer(Set.of(second));
    assertTrue(quota.beginTransfer(Set.of(first, second)));
  }

  @Test void exceptionDoesNotLeakQuota() {
    var quota = new ShopQuota(owner->{throw new IllegalStateException();});
    var slots = Set.of(UUID.randomUUID());
    assertThrows(IllegalStateException.class, ()->quota.reserve(receiver, slots, 5, false));
    assertThrows(IllegalStateException.class, ()->quota.reserve(receiver, slots, 5, false));
  }

  @Test void legacyCountsUnlimitedAndExistingExcessIsPreserved() {
    var live = List.of(shop(UUID.randomUUID(), true), shop(UUID.randomUUID(), false));
    var quota = new ShopQuota(owner->live);
    assertEquals(1, quota.used(receiver, false));
    assertEquals(2, quota.used(receiver, true));
    assertFalse(quota.reserve(receiver, Set.of(UUID.randomUUID()), 1, true).accepted());
    assertEquals(2, quota.used(receiver, true));
  }
}
