package id.zekken.moontopia.core;

/** Normalized box in the original decoded video image. */
public final class PersonBox {
    public final float left,top,right,bottom,score;
    public PersonBox(float left,float top,float right,float bottom,float score){this.left=left;this.top=top;this.right=right;this.bottom=bottom;this.score=score;}
}
