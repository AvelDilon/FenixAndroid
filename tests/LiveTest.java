package ar.fenix52;

import java.io.*;
import java.nio.file.Files;
import java.util.zip.ZipFile;

class LiveTest implements Capture.Port, Capture.Listener {
    Capture capture;
    boolean closed, confirmed;
    int tx, packets, shown;
    String result;
    public boolean attached(){return true;}
    public void close(){closed=true;}
    public void startStream(){Verify.require(capture.ignition && ++tx==1);}
    public Stream.Packet read() throws IOException {
        if(tx==0) return null;
        if(packets>35) throw new IOException("stream not detected");
        boolean first=packets++%2==0;
        byte[] data=new byte[first?64:34];
        data[1]=0x60;
        if(first) {data[2]=-1;data[3]=0;data[42]=35;data[43]=50;}
        return new Stream.Packet(data,data.length,64);
    }
    public void ready(){capture.ignition=true;}
    public void state(String status){if(status.contains("подтверждён")) confirmed=true;}
    public void frame(byte[] frame){
        Verify.require(confirmed && frame[38]==35 && frame[39]==50);
        if(++shown==3) capture.stop=true;
    }
    public void done(String message){result=message;}
    void run() throws Exception {
        File root=Files.createTempDirectory("Fenix52-record").toFile();
        long start=System.nanoTime();
        capture=new Capture(this,()->{
            Verify.require((System.nanoTime()-start)>=3000000000L);
            return this;
        },root,"test","sha",new byte[]{123,125});
        capture.run();
        Verify.require(tx==1 && shown==3 && closed && result.contains("ZIP сохранён"));
        File zip=root.listFiles()[0];
        Trip t=Trip.open(zip);
        Verify.require(t.frames.size()==16 && t.frames.get(15)[39]==50);
        try(ZipFile z=new ZipFile(zip)) {
            Verify.require(z.getEntry("byte-profile.json")!=null);
        }
        Verify.require(zip.delete() && root.delete());
        System.out.println("Capture OK: 3s off, 1 request, 5+5 confirm, 3 updates, 16 frames saved, closed");
    }
}
