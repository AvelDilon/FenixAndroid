package ar.fenix52;

import android.app.*;
import android.content.*;
import android.content.res.*;
import android.hardware.usb.*;
import android.graphics.Insets;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
    private static final String ACCESS="ar.fenix52.USB_PERMISSION";
    private static final int EXPORT=2;
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Profile profile;
    private Panel panel;
    private MenuDrawer menu;
    private Operations ops;
    private TextView title;
    void resetPage(String s){
        target=null;step=Step.IDLE;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ops.result(s);
    }
    private void navigate(int i){
        if(ops.busy||step!=Step.IDLE){
            Toast.makeText(this,"Сначала заверши текущую операцию",Toast.LENGTH_SHORT).show();return;
        }
        if(i==5){if(ops.stage!=0)resetPage("");export();return;}
        if(i==ops.section)return;
        target=null;
        title.setText("  "+MenuDrawer.names[i]);menu.select(i);
        status.setVisibility(i==0?View.VISIBLE:View.GONE);
        choices.setVisibility(i==0?View.VISIBLE:View.GONE);
        panel.setVisibility(i==0?View.VISIBLE:View.GONE);
        ops.setVisibility(i==0?View.GONE:View.VISIBLE);
        ops.section=i;ops.result("");
        if(i==0)idle("Проверь подключение KKL и подтверди положение кабеля");
    }
    UsbManager manager;
    UsbDevice target;
    private TextView status;
    private Button action, cancel, save;
    private LinearLayout bar, choices;
    File logs, selected;
    private Capture capture;
    boolean foreground;
    private enum Step { IDLE, PERMISSION, OFF, OPENING, ON, RUNNING, STOPPING, FILE }
    private Step step=Step.IDLE;

    private final BroadcastReceiver receiver=new BroadcastReceiver() {
        @Override public void onReceive(Context c,Intent intent) {
            if(target==null) return;
            if(ACCESS.equals(intent.getAction()) && step==Step.PERMISSION) {
                if(manager.hasPermission(target)) askOff();
                else idle("Нет разрешения на доступ к USB");
            } else if(UsbManager.ACTION_USB_DEVICE_DETACHED.equals(intent.getAction())
                    && !manager.getDeviceList().containsKey(target.getDeviceName())) {
                if(ops.busy)ops.cancel();
                else if(capture!=null) stopCapture();
                else idle("Кабель отключён");
            }
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        try { profile=new Profile(getAssets()); }
        catch(Exception ex) { throw new IllegalStateException("Не удалось открыть профиль",ex); }
        logs=new File(getFilesDir(),"Logs");
        manager=(UsbManager)getSystemService(USB_SERVICE);
        panel=new Panel(this,profile);
        LinearLayout root=panel.line();
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Panel.BG);
        menu=new MenuDrawer(this,root,panel,this::navigate);
        ops=new Operations(this,panel,profile);
        menu.setBackgroundColor(Panel.BG);
        menu.setOnApplyWindowInsetsListener((v,insets)->{
            int x=panel.dp(12), top,bottom,left,right;
            if(Build.VERSION.SDK_INT>=30) {
                Insets i=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                top=i.top;bottom=i.bottom;left=i.left;right=i.right;
            } else {
                left=insets.getSystemWindowInsetLeft();right=insets.getSystemWindowInsetRight();
                top=insets.getSystemWindowInsetTop();bottom=insets.getSystemWindowInsetBottom();
            }
            v.setPadding(left+x,top+panel.dp(4),right+x,bottom+panel.dp(4));
            return insets;
        });
        if(Build.VERSION.SDK_INT>=30) getWindow().setDecorFitsSystemWindows(false);
        bar=panel.line();
        Button hamburger=panel.button("☰",()->menu.toggle(!menu.visible));
        hamburger.setTextSize(22);hamburger.setContentDescription("Меню");
        bar.addView(hamburger,new LinearLayout.LayoutParams(panel.dp(45),-1));
        title=panel.label("  Поток параметров двигателя",16,Panel.TEXT);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        bar.addView(title,panel.part(0));
        save=menu.items[5];
        root.addView(bar,panel.full(44,0));
        status=panel.label("",13,Panel.MUTED);
        status.setMaxLines(2);
        root.addView(status,panel.full(42,0));
        choices=panel.line();
        action=panel.button("",this::advance);
        cancel=panel.button("",()->{
            if(capture!=null) stopCapture(); else idle("Подготовка отменена");
        });
        choices.addView(action,new LinearLayout.LayoutParams(0,-1,1.4f));
        choices.addView(cancel,panel.part(8));
        root.addView(choices,panel.full(46,0));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,0,1);
        lp.topMargin=panel.dp(8);root.addView(panel,lp);
        ops.setVisibility(View.GONE);
        root.addView(ops,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(menu); compact(getResources().getConfiguration());
        IntentFilter filter=new IntentFilter(ACCESS);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if(Build.VERSION.SDK_INT>=33) registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver,filter);
        idle("Проверь подключение KKL и подтверди положение кабеля");
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        compact(config);
    }

    private void compact(Configuration config) {
        boolean small=config.screenHeightDp<500;
        bar.setVisibility(View.VISIBLE);
        status.getLayoutParams().height=panel.dp(small?26:42);
        choices.requestLayout();
    }

    private void controls(Step next,String text,String message) {
        step=next;action.setText(text);
        action.setEnabled(next==Step.IDLE || next==Step.OFF || next==Step.ON);
        action.setAlpha(action.isEnabled()?1:.6f);
        cancel.setVisibility(next==Step.IDLE || next==Step.FILE ? View.GONE:View.VISIBLE);
        cancel.setText(capture==null?"Отмена":"Стоп");
        cancel.setEnabled(next!=Step.FILE && next!=Step.STOPPING);
        save.setVisibility(View.VISIBLE);
        status.setTextColor(Panel.MUTED);status.setText(message);
    }

    private File[] archives() {
        File[] list=logs.listFiles((dir,name)->name.endsWith(".zip"));
        if(list==null) return new File[0];
        Arrays.sort(list,(a,b)->Long.compare(b.lastModified(),a.lastModified()));
        return list;
    }

    private void idle(String message) {
        if(ops.section!=0){resetPage(message);return;}
        target=null;
        capture=null;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        controls(Step.IDLE,"Кабель · положение 3",message);
        compact(getResources().getConfiguration());
    }

    void requestPort(){ if(step==Step.IDLE&&!ops.busy)advance(); }
    private void advance() {
        try {
            if(step==Step.ON && capture!=null) {
                controls(Step.RUNNING,"Приём","Ожидание ответа ЭБУ");
                capture.ignition=true;
            } else if(step==Step.OFF) {
                if(!foreground || target==null || !manager.hasPermission(target)) {
                    idle("Проверь доступ к USB");return;
                }
                begin();
            } else if(step==Step.IDLE) {
                if(manager==null) { idle("USB Host недоступен");return; }
                for(UsbDevice d:manager.getDeviceList().values()) if(Ftdi.matches(d)) {
                    if(target!=null) {idle("Оставь один кабель FT232R");return;}
                    target=d;
                }
                if(target==null) { idle("FT232R не найден · проверь USB OTG");return; }
                if(manager.hasPermission(target)) askOff();
                else {
                    controls(Step.PERMISSION,"Доступ к USB","Разреши доступ к FT232R");
                    PendingIntent result=PendingIntent.getBroadcast(this,0,new Intent(ACCESS).setPackage(getPackageName()),
                            PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
                    manager.requestPermission(target,result);
                }
            }
        } catch(Exception ex) {idle("Ошибка USB · "+ex.getMessage());}
    }

    private void askOff() {
        if(ops.section!=0){step=Step.IDLE;ops.granted();return;}
        panel.show(null);
        controls(Step.OFF,"Зажигание 0","Автомобиль стоит. Заглуши двигатель и выключи зажигание.");
    }

    private void begin() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        UsbDevice device=target;
        capture=new Capture(new Capture.Listener() {
            public void ready() { runOnUiThread(()->{
                if(step==Step.OPENING) controls(Step.ON,"Зажигание II","Включи зажигание II и сразу подтверди. Мотор не запускай.");
            });}
            public void state(String text) { runOnUiThread(()->{
                if(step==Step.RUNNING || step==Step.ON) controls(Step.RUNNING,"Приём",text);
            });}
            public void frame(byte[] bytes) { runOnUiThread(()->{
                if(step!=Step.RUNNING) return;
                panel.show(bytes);
                status.setTextColor(Panel.GREEN);status.setText("Идёт запись · "+capture.count+" кадров");
            });}
            public void done(String text) {runOnUiThread(()->{if(!isDestroyed())idle(text);});}
        },()->new Ftdi(manager,device),logs,profile.revision,profile.sha,profile.source);
        controls(Step.OPENING,"Подключение…","Оставь зажигание выключенным на 3 секунды");
        worker.execute(capture);
    }

    private void stopCapture() {
        capture.stop=true;
        controls(Step.STOPPING,"Сохранение…","Завершение сеанса");
    }
    @Override protected void onStart(){super.onStart();foreground=true;}
    @Override protected void onStop(){
        foreground=false;
        if(ops.busy)ops.cancel();
        else if(ops.stage>0&&step!=Step.PERMISSION) resetPage("Подготовка отменена");
        if(capture!=null) stopCapture();
        else if(step==Step.OFF) idle("Подготовка отменена");
        super.onStop();
    }
    @Override protected void onDestroy(){
        if(ops.busy)ops.cancel();
        if(capture!=null) capture.stop=true;
        worker.shutdown();unregisterReceiver(receiver);super.onDestroy();
    }

    private void export() {
        File[] list=archives();
        if(list.length==0){Toast.makeText(this,"Записей пока нет",Toast.LENGTH_SHORT).show();return;}
        String[] names=new String[list.length];
        for(int i=0;i<list.length;i++) names[i]=list[i].getName();
        new AlertDialog.Builder(this).setTitle("Сеансы").setItems(names,(d,index)->{
            selected=list[index];
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip")
                    .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,selected.getName()),EXPORT);
        }).show();
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request!=EXPORT || result!=RESULT_OK || data==null || data.getData()==null) return;
        if(selected==null) {idle("Выбери сеанс ещё раз");return;}
        Uri uri=data.getData();
        File file=selected;

        worker.execute(()->{
            try {
                try(InputStream in=new FileInputStream(file);OutputStream out=getContentResolver().openOutputStream(uri)) {
                    if(out==null) throw new IOException("Нет доступа к файлу");
                    byte[] buffer=new byte[32768];
                    for(int n;(n=in.read(buffer))>0;) out.write(buffer,0,n);
                }
                runOnUiThread(()->Toast.makeText(this,"ZIP экспортирован",Toast.LENGTH_SHORT).show());
            } catch(Exception ex) {runOnUiThread(()->Toast.makeText(this,"Ошибка экспорта · "+ex.getMessage(),Toast.LENGTH_LONG).show());}
        });
    }
}
