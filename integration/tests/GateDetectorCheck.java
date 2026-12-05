package com.holistic.staff.pilot;
public class GateDetectorCheck {
    static GateDetector newGate() { return new GateDetector(0,0,new SchoolFence(new double[][]{{0,-.001},{0,.001},{.001,.001},{.001,-.001}})); }
    static GateDetector.Crossing fix(GateDetector gate,int east,int north,int accuracy,long ms) {
        return gate.accept(north / 111195.0,east / 111195.0,accuracy,ms);
    }
    public static void main(String[] args) {
        SchoolFence concave=new SchoolFence(new double[][]{{0,0},{0,.002},{.001,.002},{.001,.001},{.002,.001},{.002,0}});
        assert concave.classify(.0015,.0015,1)==-1;
        assert concave.classify(.0005,.0015,1)==1;
        assert concave.classify(.00101,.0015,5)==0;
        GateDetector g = newGate();
        assert fix(g,0,-8,3,0)==null;
        assert fix(g,0,-1,3,3000)==null;
        GateDetector.Crossing entry=fix(g,0,8,3,10000);
        assert entry.direction.equals("entry") && entry.time==5000;
        assert fix(g,0,9,3,14000)==null;
        assert fix(g,0,-8,3,24000).direction.equals("exit");
        g=newGate();fix(g,22,-9,3,0);assert fix(g,22,9,3,12000)==null;
        g=newGate();fix(g,0,-10,3,0);assert fix(g,0,10,13,12000)==null;
        assert fix(g,0,10,3,40000)==null;
        g=newGate();fix(g,0,-10,3,3000);assert fix(g,0,10,3,2000)==null;
        assert fix(g,0,10,3,4000)==null;
        g=newGate();fix(g,0,-8,3,0);assert fix(g,0,-90,3,5000)==null;assert fix(g,0,8,3,10000)==null;
        g=newGate();assert g.accept(Double.NaN,0,3,0)==null;assert g.accept(0,0,0,1000)==null;
        System.out.println("Gate direction, timestamp, jitter band, weak fix, side passage, gap and speed checks passed");
    }
}
