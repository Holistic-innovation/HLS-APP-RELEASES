package com.holistic.staff.pilot;

public final class GateDetector {
    private final double gateLat, gateLon, metresPerDegreeLon, inwardEast, inwardNorth;
    private Fix previous;
    private Boolean lastEntry;

    public GateDetector(double gateLat, double gateLon, double centreLat, double centreLon) {
        this.gateLat = gateLat;
        this.gateLon = gateLon;
        metresPerDegreeLon = 111195 * Math.cos(Math.toRadians(gateLat));
        double east = (centreLon - gateLon) * metresPerDegreeLon;
        double north = (centreLat - gateLat) * 111195;
        double norm = Math.hypot(east, north);
        if (norm < 10) throw new IllegalArgumentException("Campus centre too close to gate");
        inwardEast = east / norm;
        inwardNorth = north / norm;
    }

    private static final class Fix {
        final double along, across;
        final long time;
        Fix(double along, double across, long time) {
            this.along = along;
            this.across = across;
            this.time = time;
        }
    }

    public static final class Crossing {
        public final String direction;
        public final long time;
        Crossing(boolean entry, long time) {
            this.direction = entry ? "entry" : "exit";
            this.time = time;
        }
    }

    public Crossing accept(double latitude, double longitude, double accuracy, long time) {
        if (!(accuracy >= 0 && accuracy <= 12)) return null;
        double east = (longitude - gateLon) * metresPerDegreeLon;
        double north = (latitude - gateLat) * 111195;
        Fix next = new Fix(east * inwardEast + north * inwardNorth,
                           east * inwardNorth - north * inwardEast, time);
        if (Math.abs(next.along) < Math.max(4, accuracy)) return null;
        Fix old = previous;
        if (old != null && time <= old.time) return null;
        previous = next;
        if (old == null) return null;
        double seconds = (time - old.time) / 1000.0;
        if (seconds > 35) { lastEntry = null; return null; }
        if (next.along * old.along >= 0) return null;
        double distance = Math.hypot(next.along - old.along, next.across - old.across);
        double fraction = -old.along / (next.along - old.along);
        double offset = old.across + (next.across - old.across) * fraction;
        if (Math.abs(offset) > 8) { lastEntry = null; return null; }
        if (seconds < 1 || distance > 50 || distance / seconds > 4) return null;
        boolean entry = next.along > 0;
        if (lastEntry != null && lastEntry == entry) return null;
        lastEntry = entry;
        return new Crossing(entry, old.time + Math.round((time - old.time) * fraction));
    }
}
