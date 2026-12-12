package com.ghostchu.quickshop.menu.browse;

/** The top row holds controls and the bottom row holds navigation. End is exclusive. */
record BrowsePagination(int number, int pages, int start, int end, int firstSlot) {

  static BrowsePagination of(final int size, final int requested, final int rows, final int configuredSlot) {
    final int footer = (rows - 1) * 9;
    final int first = configuredSlot >= 9 && configuredSlot < footer? configuredSlot : 9;
    final int capacity = footer - first;
    final int pages = size == 0? 1 : 1 + (size - 1) / capacity;
    final int number = Math.clamp(requested, 1, pages);
    final int start = (number - 1) * capacity;
    return new BrowsePagination(number, pages, start, start + Math.min(size - start, capacity), first);
  }

  int previous() {
    return number == 1? pages : number - 1;
  }

  int next() {
    return number == pages? 1 : number + 1;
  }
}
