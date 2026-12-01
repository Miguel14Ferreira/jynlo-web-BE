package com.example.desporto24.service;

import java.util.Map;

/**
 * F1-style tie-break for race championships: whoever has more wins is ahead; if equal, more 2nd places,
 * then more 3rd places, and so on down the order.
 */
final class RaceCountback {
    private RaceCountback() {}

    /** Positive when {@code a} is ahead of {@code b}, negative when behind, 0 when every place count is equal. */
    static int compare(Map<Integer, Integer> a, Map<Integer, Integer> b) {
        int last = Math.max(maxPlace(a), maxPlace(b));
        for (int place = 1; place <= last; place++) {
            int c = Integer.compare(a.getOrDefault(place, 0), b.getOrDefault(place, 0));
            if (c != 0) return c;
        }
        return 0;
    }

    private static int maxPlace(Map<Integer, Integer> counts) {
        int max = 0;
        for (Integer place : counts.keySet()) if (place != null && place > max) max = place;
        return max;
    }
}
