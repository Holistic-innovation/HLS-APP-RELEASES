package com.holistic.staff.pilot;

public final class GateDetector {
    private final SchoolFence fence;
    private final double gateX,gateY;
    private Fix previous;
    public GateDetector(double gateLat,double gateLon,SchoolFence fence){
        this.fence=fence; gateX=fence.east(gateLon); gateY=fence.north(gateLat);
    }
    private static final class Fix {
        final double east, north;
        final int side;
        final long time;
        Fix(double east, double north, long time,int side) {
            this.side = side;
            this.east = east;
            this.north = north;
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
        if (!(accuracy > 0 && accuracy <= 12) || !Double.isFinite(latitude) || !Double.isFinite(longitude) || latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180) return null;
        // Retain only transient fixes in the immediate gate approach, not off-campus travel.
        if(Math.hypot(fence.east(longitude)-gateX,fence.north(latitude)-gateY)>60){previous=null;return null;}
        int side=fence.classify(latitude,longitude,Math.max(4,accuracy));
        if(side==0)return null;
        Fix next=new Fix(fence.east(longitude),fence.north(latitude),time,side);
        Fix old=previous;
        if(old!=null && time<=old.time)return null;
        previous=next;
        if(old==null || old.side==side)return null;
        double seconds=(time-old.time)/1000.0;
        double distance=Math.hypot(next.east-old.east,next.north-old.north);
        if(seconds<1 || seconds>35 || distance>50 || distance/seconds>4)return null;
        double fraction=fence.gateFraction(old.east,old.north,next.east,next.north,gateX,gateY);
        if(Double.isNaN(fraction))return null;
        boolean entry=side>0;
        return new Crossing(entry, old.time + Math.round((time - old.time) * fraction));
    }
}
