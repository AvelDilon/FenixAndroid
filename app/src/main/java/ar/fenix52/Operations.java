package ar.fenix52;

import android.app.*;
import android.widget.*;
import android.view.*;
import android.hardware.usb.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import org.json.*;

final class Operations extends ScrollView {
    private final MainActivity a;
    private final Panel ui;
    private final Profile profile;
    private final LinearLayout body;
    private final String[] modules={"Двигатель","ABS","SRS"};
    private final String[] components={"Клапан холостого хода","Вентилятор · малая скорость",
        "Вентилятор · высокая скорость","Реле кондиционера","Главное реле","Реле бензонасоса",
        "Форсунка 1","Форсунка 2","Форсунка 3","Форсунка 4","Форсунка 5"};
    private final String[] cautions={
        "Слушай клапан у дросселя. Щелчок не подтверждает полный ход.",
        "Убери инструменты и руки от вентилятора. Наблюдай с расстояния.",
        "Убери инструменты и руки от вентилятора. Наблюдай с расстояния.",
        "Держись подальше от муфты и ремней. Слушай реле.",
        "Слушай щелчок главного реле.",
        "Слушай насос у бака. При запахе бензина выключи зажигание. Исключи огонь и искры.",
        "Возможна подача топлива. Не повторяй впрыск подряд. Исключи огонь и искры. При запахе бензина выключи зажигание."
    };
    int section,block,part,stage;
    volatile boolean busy,canceled;
    private volatile Diagnostic job;
    private TextView status;
    private Button next;
    private String last="";
    private volatile int observed;
    Operations(MainActivity a,Panel ui,Profile profile) {
        super(a);this.a=a;this.ui=ui;this.profile=profile;
        body=ui.line();body.setOrientation(LinearLayout.VERTICAL);
        setVerticalScrollBarEnabled(false);addView(body);
    }
    TextView label(String s,int color){
        TextView t=ui.label(s,15,color);
        t.setPadding(ui.dp(6),ui.dp(5),ui.dp(6),ui.dp(5));
        body.addView(t,ui.full(-2,6));return t;
    }
    Button button(String s,Runnable r){
        Button b=ui.button(s,r);body.addView(b,ui.full(52,9));return b;
    }
    String pick(){
        return section==2?components[part]+" · "+Engine.TESTS[part]:modules[block];
    }
    private void source(String url){
        try{if(url.startsWith("https://"))a.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse(url)));}
        catch(android.content.ActivityNotFoundException e){Toast.makeText(a,"Нет браузера",Toast.LENGTH_SHORT).show();}
    }
    void choose(){
        new AlertDialog.Builder(a).setItems(section==2?components:modules,(d,i)->{
            if(section==2)part=i;else block=i;
            last="";show(section);
        }).show();
    }
    void show(int page){
        if(busy)return;
        section=page;stage=0;
        body.removeAllViews();scrollTo(0,0);
        if(page==0)return;
        if(page==3){
            EditText query=new EditText(a);
            query.setHint("Код или название");query.setSingleLine(true);
            query.setTextColor(Panel.TEXT);query.setHintTextColor(Panel.MUTED);
            query.setPadding(ui.dp(12),0,ui.dp(8),0);
            query.setBackground(ui.box(Panel.CARD,Panel.EDGE));
            body.addView(query,ui.full(48,8));
            List<Button> entries=new ArrayList<>();
            query.addTextChangedListener(new android.text.TextWatcher(){
                public void beforeTextChanged(CharSequence s,int a,int b,int c){}
                public void onTextChanged(CharSequence s,int a,int b,int c){}
                public void afterTextChanged(android.text.Editable e){
                    String term=e.toString().trim().toLowerCase(Profile.RU);
                    for(Button b:entries)b.setVisibility(b.getText().toString().toLowerCase(Profile.RU).contains(term)?VISIBLE:GONE);
                }
            });
            List<Integer> keys=new ArrayList<>();
            profile.faults.keys().forEachRemaining(k->keys.add(Integer.valueOf(k)));
            Collections.sort(keys);
            for(int n:keys){
                String key=String.valueOf(n),title=key+" · "+profile.faults.optString(key);
                JSONArray info=profile.catalog.optJSONObject("engine").optJSONArray(key);
                Button b=button(title,()->new AlertDialog.Builder(a).setTitle(title)
                    .setMessage("Условие\n"+info.optString(2)+"\n\nЧто проверить\n"+info.optString(3)
                     +"\n\n"+info.optString(4)+"\n"+info.optString(1)+"\n"+info.optString(5)+"\n"+info.optString(6))
                    .setNeutralButton("Источник",(d,i)->source(info.optString(7)))
                    .setNegativeButton("Таблица",(d,i)->source("https://workshop-manuals.com/volvo/v70_1997_factory/2_engine_with_mountings_and_equipment/28_ignition_and_control_systems/design_and_function/volvo_diagnostics_fenix_5_2_dtc_table/"))
                    .setPositiveButton("Закрыть",null).show());
                entries.add(b);
                b.setGravity(Gravity.CENTER_VERTICAL);b.setMinimumHeight(ui.dp(52));b.getLayoutParams().height=-2;
            }
            return;
        }
        if(page==4){
            label("FT232R · USB Host",Panel.TEXT);
            button("Проверить USB",a::requestPort);
        }else{
            button(pick()+"   ▾",this::choose);
            if(section==2)label(cautions[Math.min(part,6)],Panel.GOLD);
            label("Автомобиль стоит. Двигатель остановлен.",Panel.MUTED);
            button("Зажигание 0",()->prepare(1));
        }
        if(!last.isEmpty())label(last,Panel.TEXT).setTextIsSelectable(true);
    }
    private void prepare(int s){
        stage=s;body.removeAllViews();
        label(pick(),Panel.TEXT);
        if(s==1)button("Кабель · положение "+(section==2||block==0?3:7),a::requestPort);
        if(s==2){
            label("Включи зажигание. Двигатель не запускай.",Panel.MUTED);
            button("Зажигание II",()->prepare(3));
        }
        if(s==3){
            if(section==1){
                button("Начать чтение",()->start(false));
                button("Стереть ошибки",()->confirm(true)).setTextColor(Panel.GOLD);
            }else{
                label(cautions[Math.min(part,6)],Panel.GOLD);
                button("Начать проверку",()->confirm(false));
            }
        }
        button("Отмена",()->a.resetPage(""));
    }
    void granted(){
        if(section==4)start(false);
        else prepare(2);
    }
    void confirm(boolean erase){
        int current=section;
        new AlertDialog.Builder(a).setTitle(pick())
            .setMessage(erase?"Сохранить исходные коды, стереть их и повторно опросить выбранный блок?":
                "Двигатель остановлен, коробка на нейтрали, стояночный тормоз затянут.\n"+cautions[Math.min(part,6)]+"\nПереданную команду кнопка остановки не отменит.")
            .setNegativeButton("Отмена",null)
            .setPositiveButton(erase?"Стереть":"Запустить",(v,i)->{
                if(current==section && stage==3)start(erase);
            }).show();
    }
    void cancel(){
        canceled=true;
        Diagnostic j=job;
        if(j!=null)j.stop=true;
        observed=-1;
    }
    void start(boolean erase){
        if(busy||!a.foreground||a.target==null)return;
        UsbDevice device=a.target;
        busy=true;canceled=false;observed=0;
        body.removeAllViews();
        status=label("Подключение…",Panel.TEXT);
        next=button("Стоп",()->{cancel();next.setEnabled(false);status.setText("Завершение…");});
        a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int module=section==1?(block==1?1:block==2?88:0):0;
        String task=section==4?"USB":section==2?"DTM4-"+Engine.TESTS[part]:modules[block];
        int mechanism=section==2?Engine.TESTS[part]:0;
        a.worker.execute(()->run(device,module,erase,mechanism,task));
    }
    void update(String s){a.runOnUiThread(()->{if(busy&&!canceled)status.setText(s);});}
    void feedback(){
        a.runOnUiThread(()->{
            if(canceled||!busy)return;
            next.setVisibility(GONE);
            label("Выключи зажигание",Panel.GOLD);
            button("Есть отклик",()->observed=1);
            button("Нет отклика",()->observed=2);
            button("Без отметки",()->observed=-1);
        });
        long end=System.nanoTime()+60000000000L;
        while(!canceled && observed==0 && System.nanoTime()<end) android.os.SystemClock.sleep(50);
    }
    void run(UsbDevice dev,int module,boolean erase,int mechanism,String task){
        String result="";
        SessionLog log=null;
        Diagnostic diag=null;
        try {
            SessionLog l=log=new SessionLog(a.logs,profile.revision,profile.sha,profile.source,"logs/"+task+".csv");
            l.event(0,"BEGIN",task+" erase="+erase+" VID=0403 PID=6001 Android="+android.os.Build.VERSION.SDK_INT);
            l.flush();
            try(Ftdi wire=new Ftdi(a.manager,dev)){
                if(section==4) {
                    result="FT232R · USB открыт\n0403:6001 · "+dev.getProductName()+"\nСерийный номер "+dev.getSerialNumber();
                    l.event(0,"DEVICE",result.replace('\n',' '));
                } else {
                    diag=new Diagnostic(wire,new Diagnostic.Output(){
                        public void status(String s){update(s);}
                        public void flush()throws IOException{l.flush();}
                        public void log(long t,String key,String data)throws IOException{l.event(t,key,data);}
                        public String code(int n){
                            String k=String.valueOf(n);
                            if(module==0)return profile.faults.optString(k,null);
                            return profile.catalog.optJSONObject(module==1?"abs":"srs").optString(k,null);
                        }
                    },new Diagnostic.Real());
                    job=diag;
                    if(canceled)diag.stop=true;
                    diag.execute(module,erase,mechanism);
                }
            }
            if(diag!=null&&diag.transmitted&&!canceled){
                update("Команда передана");
                feedback();
                result=observed==1?"Есть отклик":observed==2?"Нет отклика":"Без отметки";
                l.event(diag.now(),"OBSERVED",result);
            }
        } catch(Exception e){
            result="Остановлено · "+e.getMessage();
        } finally {
            if(diag!=null){
                if(diag.attempted&&!diag.verified)result+="\nСтирание не подтверждено";
                result=diag.report.toString()+result;
            }
            if(log!=null){
                try{log.event(diag==null?0:diag.now(),"END",result.replace('\n',' '));}catch(IOException ignored){}
                try{log.finish();result+="\nZIP сохранён";}
                catch(Exception e){result+="\nОшибка архива · "+e.getMessage();}
            }else result+="\nЖурнал не создан";
            String text=result.trim();
            a.runOnUiThread(()->{
                job=null;busy=false;
                if(!a.isDestroyed())a.resetPage(text);
            });
        }
    }
    void result(String s){last=s;show(section);}
}
