package com.ghostchu.quickshop.menu.browse;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BrowsePaginationTest {
  @Test void everyEntryIsReachableExactlyOnceWithWrapAndClamping() {
    for(int rows = 3; rows <= 6; rows++) {
      for(int size = 0; size <= 256; size++) checkPages(rows, size);
      checkPages(rows, 1821);
      checkPages(rows, 8452);
    }
  }

  private void checkPages(int rows, int size) {
    int capacity = (rows - 2) * 9;
    int pages = Math.max(1, (size + capacity - 1) / capacity);
    int seen = 0;
    var page = BrowsePagination.of(size, Integer.MIN_VALUE, rows, 9);
    for(int number = 1; number <= pages; number++) {
      assertEquals(number, page.number());
      assertEquals(pages, page.pages());
      assertEquals(number == 1? pages : number - 1, page.previous());
      assertEquals(seen, page.start());
      seen += Math.min(capacity, size - seen);
      assertEquals(seen, page.end());
      page = BrowsePagination.of(size, page.next(), rows, 9);
    }
    assertEquals(1, page.number());
    assertEquals(size, seen);
    assertEquals(pages, BrowsePagination.of(size, Integer.MAX_VALUE, rows, 9).number());
  }

  @Test void handlesShiftedStartAndSmallerResults() {
    assertEquals(new BrowsePagination(2, 2, 36, 48, 9), BrowsePagination.of(48, 2, 6, 9));
    assertEquals(new BrowsePagination(2, 2, 33, 48, 12), BrowsePagination.of(48, 2, 6, 12));
    assertEquals(new BrowsePagination(1, 1, 0, 3, 9), BrowsePagination.of(3, 2, 6, 9));
    assertEquals(new BrowsePagination(1, 1, 0, 0, 9), BrowsePagination.of(0, 2, 6, 45));
  }
}
