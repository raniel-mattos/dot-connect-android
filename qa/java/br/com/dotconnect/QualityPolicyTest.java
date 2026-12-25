package br.com.dotconnect;
public final class QualityPolicyTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        QualityPolicy q=new QualityPolicy();
        check(q.preferred()==QualityPolicy.BALANCED&&q.effective()==QualityPolicy.BALANCED);
        check(QualityPolicy.maxSide(0)==720&&QualityPolicy.maxSide(1)==960&&QualityPolicy.maxSide(2)==1080);
        check(QualityPolicy.bitrateCap(720)==1500000&&QualityPolicy.bitrateCap(960)==2500000&&QualityPolicy.bitrateCap(1080)==3500000);
        check(q.choose(QualityPolicy.SHARP,1000,0));
        check(!q.sample(5000,0,true,4,190,180,2));
        check(!q.sample(9000,0,true,4,190,180,2)); // cooldown
        check(q.sample(13000,0,true,4,190,180,2)&&q.effective()==QualityPolicy.BALANCED);
        check(!q.choose(QualityPolicy.SHARP,14000,0)); // same selection can't override adaptive fallback
        check(!q.sample(17000,0,true,4,190,180,2));check(!q.sample(21000,0,true,4,190,180,2));
        check(q.sample(25000,0,true,4,190,180,2)&&q.effective()==QualityPolicy.FLUID);
        for(long t=29000;t<57000;t+=4000)check(!q.sample(t,0,true,0,30,20,0));
        check(q.sample(57000,0,true,0,30,20,0)&&q.effective()==QualityPolicy.BALANCED);
        check(q.sample(58000,3,false,0,0,0,0)&&q.effective()==QualityPolicy.FLUID); // thermal wins immediately
        for(long t=62000;t<130000;t+=4000)check(!q.sample(t,0,false,0,0,0,0)); // no upshift on static/no sample
        check(!q.choose(QualityPolicy.SHARP,130000,3));check(q.effective()==QualityPolicy.FLUID);
        check(!q.choose(QualityPolicy.FLUID,131000,0));check(q.preferred()==QualityPolicy.FLUID);
        for(long t=135000;t<200000;t+=4000)check(!q.sample(t,0,true,0,20,10,0)); // never exceeds user choice
        check(QualityPolicy.adaptiveBitrate(280000,300000,100000,2)==280000); // no increase when hardware max < nominal floor
        check(QualityPolicy.adaptiveBitrate(500000,1200000,450000,3)==450000); // respect minimum
        check(QualityPolicy.adaptiveBitrate(1000000,1200000,100000,3)==800000);
        check(QualityPolicy.adaptiveBitrate(1190000,1200000,100000,0)==1200000);
        QualityPolicy unknown=new QualityPolicy();check(QualityPolicy.thermalCap(-1)==QualityPolicy.BALANCED);
        check(!unknown.choose(QualityPolicy.SHARP,1000,-1)&&unknown.preferred()==QualityPolicy.SHARP&&unknown.effective()==QualityPolicy.BALANCED);
        for(long t=5000;t<50000;t+=4000)check(!unknown.sample(t,-1,true,0,20,10,0));
        check(unknown.effective()==QualityPolicy.BALANCED);
        try{q.choose(9,200000,0);throw new AssertionError();}catch(IllegalArgumentException expected){}
        System.out.println("PASS quality tiers, cooldown/fallback/recovery, thermal cap, no static upshift, explicit preference");
    }
}
