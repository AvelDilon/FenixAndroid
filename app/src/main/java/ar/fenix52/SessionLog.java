package ar.fenix52;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.zip.*;

// Keep flushed CSV until the ZIP is complete, even if the process is interrupted.
final class SessionLog {
    private static final String END = new String("end");
    private final BlockingQueue<String> queue=new ArrayBlockingQueue<>(8192);
    private final File raw, zip;
    private final String entry;
    private final String barrier=new String("flush");
    private final Semaphore flushed=new Semaphore(0);
    private final Thread writer;
    private final String revision, sha;
    private final byte[] source;
    private volatile IOException failure;

    SessionLog(File logs, String revision, String sha, byte[] source) throws IOException {
        this(logs,revision,sha,source,"live/live-10400.csv");
    }
    SessionLog(File logs,String revision,String sha,byte[] source,String entry) throws IOException {
        this.entry=entry;
        this.revision=revision;this.sha=sha;this.source=source;
        if (!logs.isDirectory() && !logs.mkdirs()) throw new IOException("Не удалось создать Logs");
        String stamp=DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC).format(Instant.now());
        String name="Fenix52-session-"+stamp+"-"+UUID.randomUUID().toString().substring(0,8);
        raw=new File(logs,name+".csv");
        zip=new File(logs,name+".zip");
        if(!raw.createNewFile()) throw new IOException("Не удалось начать запись");
        writer=new Thread(this::write,"Fenix52-log");
        writer.start();
    }

    private void write() {
        try(BufferedWriter out=new BufferedWriter(new OutputStreamWriter(new FileOutputStream(raw),StandardCharsets.UTF_8))) {
            out.write("# FENIX52 Android 0.2.1 "+entry+" UTC="+Instant.now()+"\n");
            out.write("# profile="+revision+" sha256="+sha+"\n");
            long flush=System.nanoTime();
            while(true) {
                String line=queue.poll(500,TimeUnit.MILLISECONDS);
                if(line==END) break;
                if(line==barrier){out.flush();flushed.release();continue;}
                if(line!=null) { out.write(line); out.newLine(); }
                if(System.nanoTime()-flush>500000000L) { out.flush(); flush=System.nanoTime(); }
            }
        } catch(Exception e) { failure=new IOException("Ошибка записи журнала",e); }
    }

    void flush() throws IOException {
        check();
        try {
            if(!queue.offer(barrier)||!flushed.tryAcquire(1,TimeUnit.SECONDS))
                throw new IOException("Не удалось записать исходные данные");
            check();
        }catch(InterruptedException e){throw new IOException(e);}
    }

    void check() throws IOException { if(failure!=null) throw failure; }

    void event(long ms,String kind,String data) throws IOException {
        check();
        if(!queue.offer(ms+","+kind+","+data)) throw new IOException("Переполнена очередь записи");
    }

    void rx(long ms,Stream.Packet p) throws IOException {
        if(p.errors!=0) event(ms,"LINE_ERROR","status="+p.errors);
        if(p.bytes.length==0) return;
        String digits="0123456789ABCDEF";
        StringBuilder line=new StringBuilder();
        for(byte v:p.bytes) {
            if(line.length()>0) line.append(' ');
            line.append(digits.charAt((v&255)>>4)).append(digits.charAt(v&15));
        }
        event(ms,p.errors==0?"RX":"RX_UNTRUSTED",line.toString());
    }

    File finish() throws IOException,InterruptedException {
        while(!queue.offer(END,100,TimeUnit.MILLISECONDS)) check();
        writer.join();
        check();
        File pending=new File(zip+".part");
        try(ZipOutputStream z=new ZipOutputStream(new FileOutputStream(pending));
            InputStream in=new FileInputStream(raw)) {
            z.putNextEntry(new ZipEntry(entry));
            byte[] bytes=new byte[8192];
            for(int n;(n=in.read(bytes))>0;) z.write(bytes,0,n);
            z.closeEntry();
            z.putNextEntry(new ZipEntry("byte-profile.json"));
            z.write(source);
            z.closeEntry();
        }
        try(ZipFile z=new ZipFile(pending)) {
            verify(z,entry,new FileInputStream(raw));
            verify(z,"byte-profile.json",new ByteArrayInputStream(source));
        }
        if(!pending.renameTo(zip)) throw new IOException("Не удалось сохранить ZIP");
        if(!raw.delete()) throw new IOException("ZIP готов, исходный файл остался в Logs");
        return zip;
    }

    private static void verify(ZipFile zip,String name,InputStream original)throws IOException {
        try(InputStream a=new BufferedInputStream(original)){
            ZipEntry member=zip.getEntry(name);
            if(member==null)throw new IOException("В архиве отсутствует "+name);
            CRC32 crc=new CRC32();
            try(InputStream b=new BufferedInputStream(zip.getInputStream(member))){
                byte[] one=new byte[8192],two=new byte[8192];
                DataInputStream input=new DataInputStream(b);
                for(int n;(n=a.read(one))>0;){
                    input.readFully(two,0,n);
                    crc.update(two,0,n);
                    for(int i=0;i<n;i++)if(one[i]!=two[i])throw new IOException("Данные ZIP отличаются");
                }
                if(b.read()!=-1 || crc.getValue()!=member.getCrc())throw new IOException("Ошибка проверки ZIP");
            }
        }
    }
}
