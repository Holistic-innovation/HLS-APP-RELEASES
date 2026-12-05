package com.holistic.staff.pilot;

/** Local metre projection for the surveyed school footprint. Corners are latitude, longitude. */
public final class SchoolFence {
    final double[] x,y;
    final double lat,lon,k;
    public SchoolFence(double[][] corners){
        if(corners.length<3) throw new IllegalArgumentException("Three corners required");
        lat=corners[0][0]; lon=corners[0][1]; k=111195*Math.cos(Math.toRadians(lat));
        x=new double[corners.length]; y=new double[corners.length];
        for(int i=0;i<x.length;i++){x[i]=east(corners[i][1]);y[i]=north(corners[i][0]);}
    }
    double east(double longitude){return (longitude-lon)*k;}
    double north(double latitude){return (latitude-lat)*111195;}
    public int classify(double latitude,double longitude,double accuracy){
        double a=east(longitude),b=north(latitude);
        boolean inside=false;
        for(int i=0,j=x.length-1;i<x.length;j=i++){
            double dx=x[i]-x[j],dy=y[i]-y[j],length2=dx*dx+dy*dy;
            if(length2==0)return 0;
            double t=Math.max(0,Math.min(1,((a-x[j])*dx+(b-y[j])*dy)/length2));
            if(Math.hypot(a-x[j]-t*dx,b-y[j]-t*dy)<=accuracy)return 0;
            if((y[i]>b)!=(y[j]>b) && a<x[j]+(b-y[j])*dx/dy)inside=!inside;
        }
        return inside?1:-1;
    }
    // Return the fraction of the walk at the sole intersection, if it is near the gate.
    double gateFraction(double ax,double ay,double bx,double by,double gx,double gy){
        double found=Double.NaN,dx=bx-ax,dy=by-ay;
        for(int i=0,j=x.length-1;i<x.length;j=i++){
            double ex=x[i]-x[j],ey=y[i]-y[j],den=dx*ey-dy*ex;
            if(Math.abs(den)<1e-9)continue;
            double px=x[j]-ax,py=y[j]-ay,t=(px*ey-py*ex)/den,u=(px*dy-py*dx)/den;
            if(t<0||t>1||u<0||u>1)continue;
            if(Math.hypot(ax+t*dx-gx,ay+t*dy-gy)>8 || (!Double.isNaN(found)&&Math.abs(found-t)>1e-6))return Double.NaN;
            found=t;
        }
        return found;
    }
}
