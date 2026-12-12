package com.ghostchu.quickshop.util.matcher.item;

import com.ghostchu.quickshop.QuickShop;
import com.ghostchu.quickshop.api.event.general.ShopItemMatchEvent;
import com.ghostchu.quickshop.platform.Platform;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BukkitGroupingMatcherTest {
  @Test void verifiedGroupingClonesOnlyTheRequestedSideOncePerEvent() {
    try(var f = new Fixture()) {
      when(f.server.getVersion()).thenReturn("26.2-DEV-3893397 (MC: 26.2)");
      var matcher = new BukkitItemMatcherImpl(f.plugin).createGroupingMatcher(true);
      var a = f.item("a", 7);
      var b = f.item("b", 9);
      var events = new ArrayList<ShopItemMatchEvent>();
      doAnswer(call->{
        ShopItemMatchEvent event = call.getArgument(0);
        assertEquals(ShopItemMatchEvent.class, event.getClass());
        events.add(event);
        event.matches(true);
        return null;
      }).when(f.manager).callEvent(any(ShopItemMatchEvent.class));

      assertTrue(matcher.test(a, b));
      assertTrue(matcher.test(a, b));
      verify(a, never()).clone();
      verify(b, never()).clone();
      var first = events.getFirst();
      var copy = first.comparison();
      assertSame(copy, first.comparison());
      copy.setAmount(25);
      assertEquals(25, first.comparison().getAmount());
      verify(b).clone();
      verify(a, never()).clone();
      assertEquals(9, b.getAmount());
      assertEquals(9, events.getLast().comparison().getAmount());
      assertNotSame(a, first.original());
      assertSame(first.original(), first.original());
      verify(a).clone();
      verify(b, times(2)).clone();
      verifyNoInteractions(f.platform);
    }
  }

  @Test void publicConstructorAndEagerFallbackKeepOriginalSemantics() {
    try(var f = new Fixture()) {
      var a = f.item("a", 7);
      var b = f.item("b", 9);
      var event = new ShopItemMatchEvent(a, null);
      assertSame(a, event.original());
      assertNull(event.comparison());
      doAnswer(call->{
        ShopItemMatchEvent accepted = call.getArgument(0);
        accepted.matches(true);
        return null;
      }).when(f.manager).callEvent(any(ShopItemMatchEvent.class));
      when(f.server.getVersion()).thenReturn("other");
      assertTrue(new BukkitItemMatcherImpl(f.plugin).createGroupingMatcher(true).test(a, b));
      when(f.server.getVersion()).thenReturn("26.2-DEV-3893397 (MC: 26.2)");
      var matcher = new BukkitItemMatcherImpl(f.plugin);
      assertTrue(matcher.matches(a, b));
      assertTrue(matcher.createGroupingMatcher(false).test(a, b));
      b.setAmount(0);
      assertTrue(matcher.createGroupingMatcher(true).test(a, b));
      verify(a, times(4)).clone();
      verify(b, times(4)).clone();
    }
  }

  @Test void verifiedCoreSkipsReverseOnlyForOwnedNonemptyNativeSnapshots() {
    try(var f = new Fixture()) {
      when(f.server.getVersion()).thenReturn("26.2-DEV-3893397 (MC: 26.2)");
      var matcher = new BukkitItemMatcherImpl(f.plugin);
      var original = f.item("original", 7);
      var tester = f.item("tester", 9);
      // A true reverse result makes accidental execution of that step observable.
      f.acceptReverse = true;
      assertFalse(matcher.createGroupingMatcher(true).test(original, tester));
      verify(f.manager).callEvent(any(ShopItemMatchEvent.class));
      verify(f.platform).getItemShopId(any());
      assertTrue(matcher.createGroupingMatcher().test(original, tester));
      assertTrue(matcher.matches(original, tester));
      tester.setAmount(0);
      assertTrue(matcher.createGroupingMatcher(true).test(original, tester));
      tester.setAmount(9);
      when(tester.getType()).thenReturn(Material.AIR);
      assertTrue(matcher.createGroupingMatcher(true).test(original, tester));
    }
  }

  @Test void unknownCoreRetainsReverseGroupingCheck() {
    try(var f = new Fixture()) {
      when(f.server.getVersion()).thenReturn("26.2-DEV-other (MC: 26.2)");
      var matcher = new BukkitItemMatcherImpl(f.plugin);
      f.acceptReverse = true;
      assertTrue(matcher.createGroupingMatcher(true).test(f.item("original", 7), f.item("tester", 9)));
    }
  }

  @Test void missingIdsAreReadOnceWhileEveryComparisonGetsFreshEventCopies() {
    try(var f = new Fixture()) {
      ItemStack a = f.item("a", 7);
      ItemStack b = f.item("b", 9);
      var matches = f.matcher.createGroupingMatcher();
      for(int i = 0; i < 3; i++) assertFalse(matches.test(a, b));
      verify(f.platform, times(1)).getItemShopId(any());
      verify(f.manager, times(3)).callEvent(any(ShopItemMatchEvent.class));
      verify(a, times(4)).clone();
      verify(b, times(4)).clone();
      assertEquals(6, f.eventCopies.size());
      assertEquals(6, f.eventCopies.stream().distinct().count());
    }
  }

  @Test void sharedIdsMergeDifferentItemsAndReadEachNormalizedSnapshotOnce() {
    try(var f = new Fixture()) {
      f.ids.put("a", "shared");
      f.ids.put("b", "shared");
      ItemStack a = f.item("a", 7);
      ItemStack b = f.item("b", 9);
      var matches = f.matcher.createGroupingMatcher();
      assertTrue(matches.test(a, b));
      assertTrue(matches.test(a, b));
      verify(f.platform, times(2)).getItemShopId(any());
      assertEquals(7, a.getAmount());
      assertEquals(9, b.getAmount());
    }
  }

  @Test void listenerMutationCannotReachSourcesOrCachedNormalizedItems() {
    try(var f = new Fixture()) {
      f.mutateEvents = true;
      ItemStack a = f.item("a", 7);
      ItemStack b = f.item("b", 9);
      var matches = f.matcher.createGroupingMatcher();
      assertFalse(matches.test(a, b));
      assertFalse(matches.test(a, b));
      assertEquals(7, a.getAmount());
      assertEquals(9, b.getAmount());
      assertTrue(f.eventCopies.stream().allMatch(item->item.getAmount() == 99));
      assertTrue(f.idCopies.stream().allMatch(item->item.getAmount() == 1));
      assertTrue(f.idCopies.stream().noneMatch(f.eventCopies::contains));
    }
  }

  @Test void eventAcceptanceSkipsNormalizationAndIdLookups() {
    try(var f = new Fixture()) {
      f.acceptEvents = true;
      ItemStack a = f.item("a", 7);
      ItemStack b = f.item("b", 9);
      var matches = f.matcher.createGroupingMatcher();
      assertTrue(matches.test(a, b));
      assertTrue(matches.test(a, b));
      verifyNoInteractions(f.platform);
      verify(a, times(2)).clone();
      verify(b, times(2)).clone();
    }
  }

  @Test void directSimilaritySkipsEventsAndPreparation() {
    try(var f = new Fixture()) {
      ItemStack a = f.item("same", 7);
      ItemStack b = f.item("same", 9);
      assertTrue(f.matcher.createGroupingMatcher().test(a, b));
      verifyNoInteractions(f.platform, f.manager);
      verify(a, never()).clone();
      verify(b, never()).clone();
    }
  }

  @Test void nextGroupingContextReadsNewIds() {
    try(var f = new Fixture()) {
      ItemStack a = f.item("a", 7);
      ItemStack b = f.item("b", 9);
      assertFalse(f.matcher.createGroupingMatcher().test(a, b));
      f.ids.put("a", "new");
      f.ids.put("b", "new");
      assertTrue(f.matcher.createGroupingMatcher().test(a, b));
      verify(f.platform, times(3)).getItemShopId(any());
    }
  }

  @Test void nullInputsRetainTheirOriginalOutcomes() {
    try(var f = new Fixture()) {
      ItemStack a = f.item("a", 7);
      var matches = f.matcher.createGroupingMatcher();
      assertTrue(matches.test(null, null));
      assertFalse(matches.test(null, a));
      assertFalse(matches.test(a, null));
      verifyNoInteractions(f.platform, f.manager);
    }
  }

  private static final class Fixture implements AutoCloseable {
    final QuickShop plugin = mock(QuickShop.class);
    final Platform platform = mock(Platform.class);
    final PluginManager manager = mock(PluginManager.class);
    final Server server = mock(Server.class);
    final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
    final BukkitItemMatcherImpl matcher = new BukkitItemMatcherImpl(plugin);
    final Map<ItemStack, String> keys = new IdentityHashMap<>();
    final Map<String, String> ids = new HashMap<>();
    final List<ItemStack> eventCopies = new ArrayList<>();
    final List<ItemStack> idCopies = new ArrayList<>();
    boolean acceptEvents;
    boolean mutateEvents;
    boolean acceptReverse;

    Fixture() {
      when(plugin.platform()).thenReturn(platform);
      bukkit.when(Bukkit::getPluginManager).thenReturn(manager);
      bukkit.when(Bukkit::getServer).thenReturn(server);
      when(platform.getItemShopId(any())).thenAnswer(call->{
        ItemStack item = call.getArgument(0);
        assertEquals(1, item.getAmount());
        idCopies.add(item);
        return ids.get(keys.get(item));
      });
      doAnswer(call->{
        ShopItemMatchEvent event = call.getArgument(0);
        eventCopies.add(event.original());
        eventCopies.add(event.comparison());
        if(mutateEvents) {
          event.original().setAmount(99);
          event.comparison().setAmount(99);
        }
        event.matches(acceptEvents);
        return null;
      }).when(manager).callEvent(any(ShopItemMatchEvent.class));
    }

    ItemStack item(String key, int initialAmount) {
      ItemStack item = mock(ItemStack.class);
      AtomicInteger amount = new AtomicInteger(initialAmount);
      keys.put(item, key);
      when(item.getType()).thenReturn(Material.STONE);
      when(item.getAmount()).thenAnswer(call->amount.get());
      when(item.isEmpty()).thenAnswer(call->amount.get() <= 0 || item.getType() == Material.AIR);
      doAnswer(call->{ amount.set(call.getArgument(0)); return null; }).when(item).setAmount(anyInt());
      when(item.isSimilar(any())).thenAnswer(call->(acceptReverse && amount.get() == 1)
          || key.equals(keys.get(call.getArgument(0))));
      when(item.clone()).thenAnswer(call->item(key, amount.get()));
      return item;
    }

    @Override public void close() { bukkit.close(); }
  }
}
