package ar.fenix52;

import java.util.*;
import java.io.*;
import static ar.fenix52.Diagnostic.require;

final class Engine {
    static final int[] TESTS={223,514,515,342,222,343,115,125,135,145,155};
    final Diagnostic d;
    long previous=-1;
    String phase;
    Engine(Diagnostic d){this.d=d;}
    boolean sample(int limit) throws IOException {
        d.check();
        boolean high=d.port.high();
        long t=d.now();
        d.out.log(t,high?"RX1":"RX0",phase);
        require(previous<0||t-previous<=limit,"Пропуск опроса "+(t-previous)+" мс · "+phase);
        previous=t;
        return high;
    }
    void hold(int ms,String label) throws IOException {
        phase=label;
        long end=d.now()+ms;
        do{sample(100);d.time.pause(2);}while(d.now()<end);
    }
    void level(boolean low) throws IOException {
        d.port.low(low);
        d.log("TX",low?"0":"1");
    }
    int request(boolean prime) throws IOException {
        phase="idle";
        require(sample(100),"Линия занята");
        try{level(true);hold(500,"request");}finally{level(false);}
        hold(prime?1000:500,"wait");
        phase="receive";
        long start=d.now(),lo=0,hi=start;
        int count=0,code=0,digits=0;
        boolean was=true;
        while(true){
            boolean high=sample(100);
            long t=d.now();
            require(t!=start||digits!=0||high,"Приём внутри импульса");
            if(was&&count>0&&t-hi>=2000){
                code=code*10+count;count=0;start=hi+2000;
                if(++digits==3)return code;
            }
            require(!was||count>0||t-start<=5000,"Нет импульсов двигателя");
            if(was&&!high)lo=t;
            if(!was&&high){
                require(t-lo>=200&&t-lo<=1500&&++count<=9,"Неверный импульс");
                hi=t;
            }
            require(high||t-lo<=1500,"Линия удерживается в нуле");
            was=high;d.time.pause(2);
        }
    }
    List<Integer> cycle(String name) throws IOException {
        d.stage(name);
        d.log("PRIME",""+request(true));
        List<Integer> list=new ArrayList<>();
        for(int i=0;i<16;i++){
            hold(700,"between");
            int code=request(false);
            String label=d.out.code(code);
            d.log("CODE",""+code);
            require(label!=null,"Неизвестный код "+code);
            if(!list.isEmpty()&&code==list.get(0)){
                d.note(name);
                for(int n:list)d.note(n+" · "+d.out.code(n));
                return list;
            }
            require(!list.contains(code)&&!list.contains(111)&&(code!=111||list.isEmpty()),"Противоречивый ответ");
            list.add(code);d.stage(name+" · "+list);
        }
        throw new IOException("Неполный цикл кодов");
    }
    void stable(boolean high,int timeout,int duration,String label)throws IOException{
        phase=label;
        long end=d.now()+timeout,since=-1;
        while(d.now()<end){
            if(sample(100)!=high)since=-1;
            else if(since<0)since=d.now();
            else if(d.now()-since>=duration)return;
            d.time.pause(2);
        }
        throw new IOException("Нет подтверждения · "+phase);
    }
    void erasePulse()throws IOException{
        d.check();d.attempted=true;
        try {level(true);hold(5500,"erase");}
        finally {level(false);}
    }
    void codes(boolean erase)throws IOException{
        hold(1000,"idle");
        cycle(erase?"До стирания":"Двигатель");
        if(!erase)return;
        d.out.flush();previous=-1;
        stable(true,1000,20,"ready");
        d.stage("Стирание двигателя");
        erasePulse();
        stable(true,1000,20,"release");
        stable(false,10000,20,"ack");
        erasePulse();
        stable(true,10000,100,"released");
        hold(1000,"settle");
        cycle("После стирания");d.verified=true;
    }
    void quiet(int ms,int limit)throws IOException{
        long end=d.now()+ms;
        do{require(sample(limit),"Линия занята");d.time.pause(1);}while(d.now()<end);
    }
    void pulse(boolean low,int ms)throws IOException {
        long start=d.now();
        int limit=ms==50?10:45;
        while(true){
            boolean match=sample(limit)!=low;
            long elapsed=d.now()-start;
            require(match||elapsed<limit,"Эхо кабеля не совпало");
            if(elapsed>=ms){
                require(elapsed<=ms+limit,"Сбой длительности импульса");
                return;
            }
            d.time.pause(1);
        }
    }
    void train(int count,int ms)throws IOException {
        d.check();d.train=true;
        try {
            for(int i=0;i<count;i++){
                if(i>0)pulse(false,ms);
                try{level(true);pulse(true,ms);}finally{level(false);}
            }
        }finally{d.train=false;}
    }
    void release()throws IOException {
        long start=d.now();
        while(!sample(12)){
            require(d.now()-start<10,"Линия осталась активной");
            d.time.pause(1);
        }
    }
    long edge(boolean high,int ms)throws IOException{
        long end=d.now()+ms;
        do{
            if(sample(14)==high)return d.now();
            d.time.pause(1);
        }while(d.now()<end);
        throw new IOException("Нет перехода · "+phase);
    }
    void expect313()throws IOException {
        release();
        long last=d.now();
        for(int i=0;i<7;i++){
            long start=edge(false,i==0?5500:1100),gap=start-last;
            require(i==0?gap>=2600:(i==3||i==4)?gap>=170:gap>=25&&gap<=85,"Не получен 3-1-3");
            last=edge(true,110);
            require(last-start>=25&&last-start<=85,"Сбой 3-1-3");
        }
        quiet(600,14);
    }
    void test(int code)throws IOException {
        boolean allowed=false;
        for(int c:TESTS)if(c==code)allowed=true;
        require(allowed,"Проверка недоступна");
        phase="idle";d.stage("Проверка линии");quiet(800,12);
        phase="enter";train(4,500);
        phase="313";d.stage("Ожидание 3-1-3");expect313();
        phase="fast";d.stage("Передача "+code);train(4,50);
        for(char digit:Integer.toString(code).toCharArray()){
            phase="prompt";release();
            long start=d.now(),edge=edge(false,700);
            require(edge-start>=235,"Ранний сигнал");
            do{d.time.pause(1);require(!sample(12),"Короткая помеха");}while(d.now()-edge<7);
            phase="digit_"+digit;train(digit-'0',50);
        }
        d.transmitted=true;release();
        d.stage("Проверь отклик механизма");hold(4200,"observe");
        d.note("Команда "+code+" передана. Выключи зажигание.");
    }
}
