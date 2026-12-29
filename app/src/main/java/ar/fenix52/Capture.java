package ar.fenix52;

import java.io.*;

final class Capture implements Runnable {
    interface Listener {
        void ready();
        void state(String status);
        void frame(byte[] bytes);
        void done(String result);
    }
    final Listener listener;
    interface Port extends AutoCloseable {
        Stream.Packet read() throws IOException;
        void startStream() throws IOException;
        boolean attached();
        void close();
    }
    interface Adapter { Port connect() throws IOException; }
    final File folder;
    final Adapter adapter;
    final String revision, sha;
    final byte[] profile;
    volatile int count;
    volatile boolean stop, ignition;
    private long start;

    Capture(Listener listener, Adapter adapter, File folder, String revision, String sha, byte[] profile) {
        this.listener=listener;this.adapter=adapter;this.folder=folder;
        this.revision=revision;this.sha=sha;this.profile=profile;
    }
    private long now() { return (System.nanoTime()-start)/1000000L; }

    public void run() {
        String result="Запись остановлена";
        SessionLog log=null;
        start=System.nanoTime();
        try {
            log=new SessionLog(folder,revision,sha,profile);
            log.event(now(),"MARK","pin3_ignition0_engine_off");
            while(!stop && now()<3000) Thread.sleep(25);
            if(!stop) try(Port f=adapter.connect()) {
                log.event(now(),"OPEN","FT232R 10400 8N1");
                if(!stop) listen(f,log);
            }
        } catch(Exception e) {
            result="Ошибка · "+e.getMessage();
        } finally {
            if(log!=null) {
                try { log.event(now(),"END",result+" frames_shown="+count); } catch(IOException ignored) {}
                try { log.finish(); result+=" · ZIP сохранён"; }
                catch(Exception e) { result+=" · ZIP не создан"; }
            }
            listener.done(result);
        }
    }

    private void listen(Port f,SessionLog log) throws Exception {
        Stream.Entry entry=new Stream.Entry();
        long opened=now(), on=-1, lastPacket=opened, lastDisplay=opened;
        boolean stale=false;
        listener.ready();
        while(!stop) {
            Stream.Packet packet=f.read();
            long ms=now();
            entry.tick(ms);
            log.check();
            if(packet!=null) {
                lastPacket=ms;
                log.rx(ms,packet);
                if(packet.errors!=0) entry.gap();
                else for(byte value:packet.bytes) {
                    boolean confirmed=entry.confirmed;
                    byte[] frame=entry.feed(value,ms);
                    if(!confirmed && entry.confirmed) {
                        log.event(ms,"MATCH","5+5");
                        listener.state("Поток подтверждён");
                        lastDisplay=ms;
                    }
                    if(frame!=null) {
                        count++;
                        lastDisplay=ms;
                        stale=false;
                        listener.frame(frame);
                    }
                }
            }
            if(stop) break;
            if(ms-lastPacket>3500 && !f.attached())
                throw new IOException("Кабель отключён");
            if(entry.confirmed) {
                if(!stale && ms-lastDisplay>3000) {
                    stale=true;
                    listener.state("Нет свежих кадров · последние данные");
                }
                if(ms-lastDisplay>30000) throw new IOException("Поток прерван");
                continue;
            }
            if(on<0 && ignition) {
                on=ms;
                log.event(ms,"MARK","ignition_II_engine_off");
                if(entry.requestNeeded()) {
                    log.event(ms,"TX_ATTEMPT","0F 55");
                    if(stop) break;
                    f.startStream();
                    log.event(now(),"TX_OK","0F 55");
                } else log.event(ms,"TX_SKIPPED","frames_already_seen");
                listener.state("Проверка потока · двигатель не запускай");
            }
            if(on<0 && ms-opened>=120000) throw new IOException("Истекло время подтверждения");
            if(on>=0 && ms-on>=12000) throw new IOException("Поток не подтверждён");
        }
    }
}
