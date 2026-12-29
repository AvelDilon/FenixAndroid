package ar.fenix52;

import java.io.*;
import java.util.*;

final class Diagnostic {
    interface Port extends AutoCloseable {
        void pins() throws IOException;
        void low(boolean low) throws IOException;
        boolean high() throws IOException;
        void send(int b) throws IOException;
        void baud(boolean echo) throws IOException;
        void driveBreak(boolean active) throws IOException;
        Stream.Packet poll() throws IOException;
        void close();
    }
    interface Clock {long ms(); void pause(int ms) throws IOException;}
    static class Real implements Clock {
        private final long start=System.nanoTime();
        public long ms(){return (System.nanoTime()-start)/1000000L;}
        public void pause(int ms) throws IOException {
            long end=System.nanoTime()+ms*1000000L;
            if(ms>=2)try {Thread.sleep(ms);}catch(InterruptedException e){throw new IOException("Прервано");}
            while(System.nanoTime()<end) {}
        }
    }
    interface Output {
        void log(long ms,String type,String msg) throws IOException;
        void status(String msg);
        void flush() throws IOException;
        String code(int code);
    }
    final Port port;
    final Output out;
    final Clock time;
    volatile boolean stop;
    boolean train,closing,attempted,verified,transmitted;
    final StringBuilder report=new StringBuilder();
    Diagnostic(Port port,Output out,Clock time){this.port=port;this.out=out;this.time=time;}
    long now(){return time.ms();}
    void check() throws IOException {
        if(stop&&!train&&!closing)throw new IOException("Остановлено");
    }
    void waitMs(int duration) throws IOException {
        long end=now()+duration;
        for(long n;(n=end-now())>0;){check();time.pause((int)Math.min(5,n));}
        check();
    }
    void log(String type,String msg) throws IOException {out.log(now(),type,msg);}
    void stage(String msg) throws IOException {log("STAGE",msg);out.status(msg);}
    void note(String msg) throws IOException {report.append(msg).append('\n');log("RESULT",msg);}
    static void require(boolean ok,String message) throws IOException {if(!ok)throw new IOException(message);}
    void execute(int module, boolean erase, int mechanism) throws IOException {
        check();
        if(module==0){
            require(!erase||mechanism==0,"Неверный режим");
            port.pins();
            try {
                Engine engine=new Engine(this);
                if(mechanism==0)engine.codes(erase);
                else engine.test(mechanism);
            }finally{port.low(false);}
        }else{
            require(mechanism==0&&(module==1||module==88),"Неверный блок");
            new D3(this,module).run(erase);
        }
    }
}
