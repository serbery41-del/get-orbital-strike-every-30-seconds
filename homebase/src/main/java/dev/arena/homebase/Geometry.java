package dev.arena.homebase;

public final class Geometry {
    private Geometry() {}
    public record Vec(int x,int y,int z) {
        public Vec add(Vec v){return new Vec(Math.addExact(x,v.x),Math.addExact(y,v.y),Math.addExact(z,v.z));}
        public Vec rotate(int rotation){return switch(rotation){case 0->this;case 90->new Vec(-z,y,x);case 180->new Vec(-x,y,-z);case 270->new Vec(z,y,-x);default->throw new IllegalArgumentException("Rotation must be 0, 90, 180 or 270");};}
    }
    public record Box(Vec min,Vec max) {
        public Box {if(min.x>max.x||min.y>max.y||min.z>max.z)throw new IllegalArgumentException("Invalid bounds");}
        public boolean contains(Vec p){return p.x>=min.x&&p.x<=max.x&&p.y>=min.y&&p.y<=max.y&&p.z>=min.z&&p.z<=max.z;}
        public boolean overlaps(Box b){return min.x<=b.max.x&&max.x>=b.min.x&&min.y<=b.max.y&&max.y>=b.min.y&&min.z<=b.max.z&&max.z>=b.min.z;}
        public Box transform(Vec origin,int rotation){
            Vec a=min.rotate(rotation).add(origin),b=max.rotate(rotation).add(origin);
            return new Box(new Vec(Math.min(a.x,b.x),Math.min(a.y,b.y),Math.min(a.z,b.z)),new Vec(Math.max(a.x,b.x),Math.max(a.y,b.y),Math.max(a.z,b.z)));
        }
    }
}
