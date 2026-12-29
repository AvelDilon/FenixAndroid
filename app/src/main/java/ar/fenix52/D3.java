package ar.fenix52;
import java.io.*;
import java.util.*;
import static ar.fenix52.Diagnostic.require;

final class D3 {
    final Diagnostic d;
    final int address;
    final Queue<Integer> queue=new ArrayDeque<>();
    boolean boundary;
    D3(Diagnostic d,int module){this.d=d;address=module;}
    static String hex(int... data){
        StringBuilder b=new StringBuilder();
        for(int v:data){
            if(b.length()>0)b.append(' ');
            b.append("0123456789ABCDEF".charAt(v>>4)).append("0123456789ABCDEF".charAt(v&15));
        }
        return b.toString();
    }
    static int sum(int[] data){
        int s=0;
        for(int i=0;i<data.length-1;i++)s+=data[i];
        return s&255;
    }
    int pump(boolean init)throws IOException{
        Stream.Packet packet=d.port.poll();
        if(packet==null)return 0;
        int[] bytes=new int[packet.bytes.length];
        for(int i=0;i<bytes.length;i++)bytes[i]=packet.bytes[i]&255;
        if(bytes.length>0)d.log(init?"RX_INIT":packet.errors==0?"RX":"RX_UNTRUSTED",hex(bytes));
        if(packet.errors!=0)d.log("LINE_ERROR",""+packet.errors);
        require(init||packet.errors==0,"Ошибка UART");
        for(int v:bytes)queue.add(v);
        require(queue.size()<=8192,"Переполнение буфера");
        return bytes.length;
    }
    int read(long end,boolean init)throws IOException {
        while(queue.isEmpty()){
            d.check();require(d.now()<end,"Нет ответа D3");
            if(pump(init)==0)d.time.pause(1);
        }
        d.check();return queue.remove();
    }
    void echo(int b,int ms)throws IOException{
        d.check();d.log("TX",hex(b));d.port.send(b);
        require(read(d.now()+ms,false)==b,"Нет эха KKL");
    }
    void wake()throws IOException {
        d.stage("Инициализация D3");
        d.port.baud(false);
        long until=d.now()+4000;
        while(pump(true)>0){queue.clear();d.check();require(d.now()<until,"Линия занята");}
        queue.clear();
        long t=d.now();
        boolean prev=true;
        try{
            for(int i=0;i<10;i++){
                d.check();
                require(d.now()-t-i*200<=25,"Сбой тайминга D3");
                boolean high=i==9||(i!=0&&(address&(1<<(i-1)))!=0);
                if(high!=prev)d.port.driveBreak(!high);
                prev=high;
                d.log("BIT",high?"1":"0");
                d.waitMs((int)(t+(i+1)*200-d.now()));
            }
            require(d.now()-t<=2025,"Сбой стопового бита");
        } finally {d.port.driveBreak(false);}
        long end=d.now()+1500;
        int skipped=0;
        while(read(end,true)!=0x55)require(++skipped<=64,"Нет синхронизации");
        require(read(Math.min(end,d.now()+300),true)==0xd3&&read(Math.min(end,d.now()+300),true)==0xb0,"Неверные ключи D3");
        d.waitMs(30);
        long ack=d.now()+170;
        echo(0x4f,170);
        require(read(ack,false)==(address^255),"Ошибка адреса D3");
        boundary=true;
    }
    int[] frame(long end)throws IOException {
        int first=read(end,false);
        require((first&192)==128&&(first&63)>=2,"Заголовок D3");
        int[] raw=new int[(first&63)+3];
        raw[0]=first;
        for(int i=1;i<raw.length;i++)raw[i]=read(Math.min(end,d.now()+200),false);
        require(raw[1]==19&&raw[2]==address&&sum(raw)==raw[raw.length-1],"Неверный адрес или сумма D3");
        return Arrays.copyOfRange(raw,3,raw.length-1);
    }
    private int[] exchange(int command,int arg)throws IOException{
        require((command==0xa0&&arg<0)||(command==0xb9&&arg==240)||
                (command==0xae&&(arg==1||arg==3&&address==1))||
                (command==0xaf&&arg==1&&!d.attempted&&beforeRead&&eraseRequested),"Команда запрещена");
        d.waitMs(command==0xb9?650:50);
        require(queue.isEmpty()&&pump(false)==0,"Лишние байты перед запросом");
        int[] request=arg<0?new int[]{130,address,19,command,0}:new int[]{131,address,19,command,arg,0};
        request[request.length-1]=sum(request);
        d.log("TX_INTENT",hex(request));
        boundary=false;
        if(command==0xaf)d.attempted=true;
        long[] stamps=new long[request.length];
        int n=0;
        try{
            for(int b:request){
                if(n>0)d.time.pause(5);
                d.check();
                stamps[n]=d.now();
                require(n==0||stamps[n]-stamps[n-1]<=25,"Пауза D3 больше 25 мс");
                d.port.send(b);
                n++;
            }
        }finally{
            for(int i=0;i<n;i++)d.out.log(stamps[i],"TX_OK",hex(request[i]));
        }
        long end=d.now()+300;
        for(int b:request)require(read(end,false)==b,"Неверное эхо D3");
        end=d.now()+(d.closing?700:5000);
        boolean pending=false;
        while(true){
            int[] data=frame(pending?end:Math.min(end,d.now()+1000));
            if(data[0]==126||data[0]==127){
                require(data.length>=3&&data[1]==command,"Чужой ответ D3");
                if(data[0]==126){pending=true;require(d.now()<end,"Задержка ответа");continue;}
                d.note("Отказ блока · "+hex(data));
            }else require(data[0]==command+64&&(arg<0||data.length>=2&&data[1]==arg),"Ответ на другую команду");
            boundary=true;
            return data;
        }
    }
    boolean beforeRead,eraseRequested;
    private void end()throws IOException {
        d.closing=true;
        try{require(Arrays.equals(exchange(160,-1),new int[]{224}),"Блок не подтвердил выход");}
        finally{d.closing=false;boundary=false;}
    }
    private boolean codes(String title)throws IOException{
        d.stage(title);
        int[] values=exchange(174,1);
        require(values[0]==238,"Блок отклонил чтение");
        d.note(title);
        if(values.length==2)d.note("Нет кодов");
        for(int i=2;i<values.length;i++){
            String label=d.out.code(values[i]);
            d.note(label!=null?label:"Неизвестное значение 0x"+hex(values[i]));
        }
        if(address==1)d.log("EXTRA",hex(exchange(174,3)));
        return values.length==2;
    }
    private int[] identify()throws IOException{
        int[] id=exchange(185,240);
        if(id.length==17&&id[0]==249&&id[2]==0)
            d.note("HW "+part(id,3)+" · SW "+part(id,10));
        else d.note("ID "+hex(id));
        return id;
    }
    String part(int[] a,int k){
        String part=hex(Arrays.copyOfRange(a,k,k+4)).replace(" ","");
        for(int i=k+4;i<k+7;i++)if(a[i]>=32&&a[i]<127)part+=(char)a[i];
        return part;
    }
    void run(boolean erase)throws IOException {
        eraseRequested=erase;
        try {
            d.stage("Проверка эха KKL");
            d.port.baud(true);echo(85,100);d.waitMs(500);
            wake();
            int[] id=identify();
            codes(erase?"До стирания":"Коды блока");
            if(!erase)return;
            beforeRead=true;
            require(id[0]==249,"Блок не идентифицирован");
            d.out.flush();d.stage("Стирание");
            int[] reply=exchange(175,1);
            long start=d.now();
            boolean accepted=Arrays.equals(reply,new int[]{239,1});
            d.note(accepted?"Стирание принято":"Стирание не подтверждено");
            if(address==88){
                end();
                d.stage("Пауза SRS 10 с · оставь зажигание II");
                d.waitMs(10000);
                wake();
                require(Arrays.equals(id,identify()),"Изменился ID блока SRS");
                require(d.now()-start>=10000,"Ранний опрос SRS");
            }else d.waitMs(500);
            codes(accepted?"После стирания":"Повторное чтение");
            d.verified=accepted;
        } finally {
            try {if(boundary)end();}
            finally {d.port.driveBreak(false);}
        }
    }
}
