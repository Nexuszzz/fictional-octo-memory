package id.zekken.moontopia.core;

/** The same letterbox transform is used for detector input and display overlay. */
public final class PersonGeometry {
    private PersonGeometry(){}
    public static final class Fit {
        public final float left,top,width,height;
        public Fit(float left,float top,float width,float height){this.left=left;this.top=top;this.width=width;this.height=height;}
    }
    public static Fit fit(float width,float height,float imageWidth,float imageHeight){
        if(!positive(width)||!positive(height)||!positive(imageWidth)||!positive(imageHeight))throw new IllegalArgumentException("Invalid image dimensions");
        float scale=Math.min(width/imageWidth,height/imageHeight),w=imageWidth*scale,h=imageHeight*scale;
        return new Fit((width-w)/2,(height-h)/2,w,h);
    }
    private static boolean positive(float n){return Float.isFinite(n)&&n>0;}
    private static float clamp(float n){return Math.max(0,Math.min(1,n));}
    /** Pinned EfficientDet output is [ymin,xmin,ymax,xmax]; COCO person class index is zero. */
    public static PersonBox person(float[] yxyx,float classId,float score,float threshold,Fit fit,int size){
        if(yxyx==null||yxyx.length!=4||fit==null||size<=0||!Float.isFinite(classId)||Math.abs(classId)>.001f||!Float.isFinite(score)||!Float.isFinite(threshold)||score<threshold||score>1||threshold<0||threshold>1)return null;
        for(float n:yxyx)if(!Float.isFinite(n))return null;
        float l=clamp((yxyx[1]*size-fit.left)/fit.width),t=clamp((yxyx[0]*size-fit.top)/fit.height);
        float r=clamp((yxyx[3]*size-fit.left)/fit.width),b=clamp((yxyx[2]*size-fit.top)/fit.height);
        return r>l&&b>t?new PersonBox(l,t,r,b,score):null;
    }
}
