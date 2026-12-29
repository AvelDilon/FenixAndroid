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
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Profile profile;
    private Panel panel;
    private UsbManager manager;
    private UsbDevice target;
    private TextView status;
    private Button action, cancel, save;
    private LinearLayout bar, choices;
    private File logs, selected;
    private Capture capture;
    private boolean foreground;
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
                if(capture!=null) stopCapture();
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
        root.setOnApplyWindowInsetsListener((v,insets)->{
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
        TextView title=panel.label("FENIX 5.2",21,Panel.TEXT);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        bar.addView(title,panel.part(0));
        bar.addView(panel.label("B5252S",14,Panel.MUTED),new LinearLayout.LayoutParams(-2,-1));
        save=panel.button("Экспорт ZIP",this::export);
        LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(-2,-1);
        slp.leftMargin=panel.dp(12);bar.addView(save,slp);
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
        setContentView(root); compact(getResources().getConfiguration());
        IntentFilter filter=new IntentFilter(ACCESS);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if(Build.VERSION.SDK_INT>=33) registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver,filter);
        idle("Подключи KKL по USB и подтверди положение кабеля");
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        compact(config);
    }

    private void compact(Configuration config) {
        boolean small=config.screenHeightDp<500;
        bar.setVisibility(small && save.getVisibility()!=View.VISIBLE ? View.GONE:View.VISIBLE);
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
        save.setVisibility(next==Step.IDLE && archives().length>0 ? View.VISIBLE:View.GONE);
        status.setTextColor(Panel.MUTED);status.setText(message);
    }

    private File[] archives() {
        File[] list=logs.listFiles((dir,name)->name.endsWith(".zip"));
        if(list==null) return new File[0];
        Arrays.sort(list,(a,b)->Long.compare(b.lastModified(),a.lastModified()));
        return list;
    }

    private void idle(String message) {
        target=null;
        capture=null;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        controls(Step.IDLE,"Кабель · положение 3",message);
        compact(getResources().getConfiguration());
    }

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
        if(capture!=null) stopCapture();
        else if(step==Step.OFF) idle("Подготовка отменена");
        super.onStop();
    }
    @Override protected void onDestroy(){
        if(capture!=null) capture.stop=true;
        worker.shutdown();unregisterReceiver(receiver);super.onDestroy();
    }

    private void export() {
        File[] list=archives();
        if(list.length==0) return;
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
        controls(Step.FILE,"Сохранение…","Экспорт ZIP");
        worker.execute(()->{
            try {
                try(InputStream in=new FileInputStream(file);OutputStream out=getContentResolver().openOutputStream(uri)) {
                    if(out==null) throw new IOException("Нет доступа к файлу");
                    byte[] buffer=new byte[32768];
                    for(int n;(n=in.read(buffer))>0;) out.write(buffer,0,n);
                }
                runOnUiThread(()->idle("ZIP экспортирован"));
            } catch(Exception ex) {runOnUiThread(()->idle("Ошибка экспорта · "+ex.getMessage()));}
        });
    }
}
