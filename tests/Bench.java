package ar.fenix52;
import java.io.*;
import java.util.*;
import static ar.fenix52.Verify.require;

class Bench implements Diagnostic.Port, Diagnostic.Clock, Diagnostic.Output {
    final Diagnostic job=new Diagnostic(this,this,this);
    long t,edge;
    int pulse,erases,reads,mechanism,address,starts;
    boolean low,bad,missing,refusal,stale;
    List<long[]> lows=new ArrayList<>();
    public long ms(){return t;}
    public void pause(int ms){t+=ms;}
    public void close(){}
    public void log(long t,String key,String data){}
    public void status(String s){}
    public void flush(){}
    public String code(int n){return ""+n;}
    public void pins(){}
    public boolean high(){
        for(long[] a:lows)if(t>=a[0]&&t<a[1])return false;
        return !low;
    }
    public void low(boolean value){
        if(low==value)return;
        low=value;
        if(low){edge=t;return;}
        pulse++;
        lows.clear();
        if(mechanism!=0){
            require(t-edge==(pulse<=4?500:50));
            if(pulse==4&&!missing)
                for(int n:new int[]{0,100,200,600,1000,1100,1200})
                    lows.add(new long[]{t+3640+n,t+3690+n});
            int first=8+mechanism/100;
            if(pulse==8||pulse==first||pulse==first+mechanism/10%10)
                lows.add(new long[]{t+352,t+450});
            return;
        }
        if(t-edge>=5000){
            require(t-edge==5500);
            if(++erases==1&&!missing)lows.add(new long[]{t+1000,t+16000});
            return;
        }
        int n=erases==0?new int[]{111,212,521,212}[reads++]:111;
        long s=t+1600;
        for(char c:(""+n).toCharArray()){
            for(int i=0;i<c-'0';i++){
                lows.add(new long[]{s,s+500});s+=1000;
            }
            s+=2500;
        }
    }
    Queue<Integer> rx=new ArrayDeque<>();
    List<Integer> frame=new ArrayList<>();
    long init=-1,cleared=-1,prev;
    boolean breaking;
    public void baud(boolean echo){if(!echo){starts++;init=-1;}}
    public void driveBreak(boolean on){
        if(init<0){if(!on)return;init=t;}
        breaking=on;
    }
    public Stream.Packet poll()throws IOException{
        if(init>=0&&t-init>=2000){
            init=-1;
            Collections.addAll(rx,85,211,176);
        }
        if(rx.isEmpty())return null;
        byte[] data=new byte[2+rx.size()];
        for(int i=2;i<data.length;i++)data[i]=rx.remove().byteValue();
        return new Stream.Packet(data,data.length,64);
    }
    void reply(int... data){
        int header=129+data.length;
        int sum=header+19+address;
        Collections.addAll(rx,header,19,address);
        for(int n:data){rx.add(n);sum+=n;}
        rx.add((sum+(bad?1:0))&255);
    }
    public void send(int v){
        rx.add(v);
        if(frame.isEmpty()&&v==85)return;
        if(frame.isEmpty()&&v==79){rx.add(255^address);return;}
        if(!frame.isEmpty())require(t-prev>=5&&t-prev<=25);
        prev=t;
        frame.add(v);
        if(frame.size()!=(frame.get(0)&63)+3)return;
        require(frame.get(1)==address&&frame.get(2)==19);
        int cmd=frame.get(3),arg=frame.get(4);
        if(cmd==185)reply(249,240,stale&&starts>1?1:0);
        else if(cmd==174&&arg==1){
            reads++;reply(126,174,120);
            if(cleared<0)reply(238,1,16);
            else{
                require(t-cleared>=(address==88?10000:500));
                reply(238,1);
            }
        }else if(cmd==174&&arg==3&&address==1)reply(238,3,7);
        else if(cmd==175){
            require(reads==1&&++erases==1);
            cleared=t;
            if(refusal)reply(127,175,17);else reply(239,1);
        }else{require(cmd==160);reply(224);}
        frame.clear();
    }
    static void run()throws Exception{
        for(int n:Engine.TESTS){
            Bench b=new Bench();b.mechanism=n;
            b.job.execute(0,false,n);
            require(!b.low&&b.job.transmitted&&b.pulse==8+n/100+n/10%10+n%10);
        }
        for(int addr:new int[]{0,1,88})for(boolean erase:new boolean[]{false,true}){
            Bench b=new Bench();b.address=addr;b.job.execute(addr,erase,0);
            require(!b.low&&!b.breaking&&b.job.verified==erase&&b.erases==(erase?(addr==0?2:1):0));
        }
        for(int i=0;i<4;i++){
            Bench b=new Bench();b.address=i<2?0:88;b.missing=i<2;b.bad=i==2;b.stale=i==3;
            b.mechanism=i==0?223:0;
            try{b.job.execute(b.address,i!=0,b.mechanism);throw new AssertionError();}
            catch(IOException e){require(!b.job.verified&&!b.low&&!b.breaking&&b.erases==i%2);}
        }
        Bench b=new Bench();b.address=88;b.refusal=true;b.job.execute(88,true,0);
        require(b.reads==2&&b.erases==1&&!b.job.verified);
        System.out.println("DTM4 x11, DTC read/clear x3 and 5 negative scenarios OK");
    }
}
