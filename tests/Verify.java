package ar.fenix52;

import java.io.*;
import java.util.*;

public class Verify {
    static void require(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        byte[] packets = new byte[69];
        packets[1]=0x60; packets[63]=4; packets[65]=8; packets[66]=5;
        Stream.Packet packet = new Stream.Packet(packets,69,64);
        require(packet.errors == 8 && packet.bytes.length == 65 && packet.bytes[61]==4 && packet.bytes[62]==5);
        require(new Stream.Packet(packets,2,64).bytes.length == 0);
        Stream.Entry entry = new Stream.Entry();
        require(entry.requestNeeded() && !entry.requestNeeded());
        entry = new Stream.Entry();
        entry.feed(255,0);entry.feed(0,0);
        entry.feed(255,0);entry.feed(1,0);
        require(entry.parser.rejected==1);
        byte[] frame = null;
        for(int i=0; i<15; i++) {
            entry.feed(255,i);
            frame=entry.feed(0,i);
            if (i==1) require(!entry.requestNeeded());
            if (i==10) require(!entry.confirmed);
            if (i==11) require(entry.confirmed);
            if (i<14) require(frame==null);
            for (int j=0; j<92; j++) {
                entry.feed(255,i);
                entry.feed(255,i);
            }
        }
        require(frame!=null && frame[91]==-1);
        entry.tick(4000);require(entry.parser.consecutive==0);
        System.out.println("Packet, status, continuity, two entry windows and single request OK");
        File tmp=java.nio.file.Files.createTempDirectory("Fenix52-check").toFile();
        SessionLog log=new SessionLog(tmp,"test","test",new byte[]{123,125});
        for (int i=0;i<3;i++) {
            byte[] start={0,0, -1,0};
            log.rx(i,new Stream.Packet(start,start.length,64));
            log.rx(i,new Stream.Packet(new byte[64],64,64));
            log.rx(i,new Stream.Packet(new byte[32],32,64));
        }
        File zip=log.finish();
        require(Trip.open(zip).frames.size()==2);
        require(tmp.listFiles().length==1 && zip.delete() && tmp.delete());
        File fail=java.nio.file.Files.createTempDirectory("Fenix52-save-check").toFile();
        log=new SessionLog(fail,"test","test",new byte[]{123,125},"logs/test.csv");
        log.event(0,"TEST","persist");log.flush();
        File raw=fail.listFiles()[0];
        File blocked=new File(raw.getPath().replace(".csv",".zip.part"));
        require(blocked.mkdir());
        try {log.finish();throw new AssertionError("Missing ZIP error");}
        catch(IOException expected) {require(raw.exists()&&raw.length()>0);}
        require(raw.delete()&&blocked.delete()&&fail.delete());
        System.out.println("Success: only ZIP. Archive failure: raw file retained.");
        System.out.println("Asynchronous log -> ZIP -> replay OK");
        Bench.run();
        new LiveTest().run();
        for (String dir: args) {
            File root=new File(dir);
            File[] logs=root.listFiles(f->f.getName().startsWith("Fenix52-session-") && f.getName().endsWith(".zip"));
            Trip t=Trip.open(logs[0]);
            int max=0;
            try(BufferedReader csv = new BufferedReader(new FileReader(new File(root,"frames.csv")))) {
                int offset=Arrays.asList(csv.readLine().split(",")).indexOf("byte_00");
                for(byte[] f:t.frames) {
                    // The earliest reference CSV includes the preceding handshake before live time zero.
                    String[] row;
                    do { row=csv.readLine().split(","); } while (Double.parseDouble(row[offset-2]) < 0);
                    for(int j=0;j<92;j++) require((f[j]&255)==Integer.parseInt(row[j+offset]));
                    max=Math.max(max,f[39]&255);
                }
                require(csv.readLine()==null);
            }
            System.out.println(logs[0].getName()+" OK "+t.frames.size()+" frames, rejected "+t.rejected+", max "+max);
        }
    }
}
