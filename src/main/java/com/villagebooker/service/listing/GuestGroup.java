package com.villagebooker.service.listing;

import java.util.List;

// Who comes: adults and the age of every child (ListingPrices: which ages are children and what they pay).
// Every guest takes a place, babies too; only the price depends on age.
public record GuestGroup(int adults, List<Integer> childAges) {

    // the search assumes two adults when the guest gave no one
    public static final GuestGroup SEARCH_DEFAULT = new GuestGroup(2, List.of());

    public GuestGroup {
        childAges = childAges == null ? List.of() : List.copyOf(childAges);
    }

    public int headcount() {
        return adults + childAges.size();
    }

    public boolean hasChildren() {
        return !childAges.isEmpty();
    }
}
