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
    private static final int IMPORT=1, EXPORT=2;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Profile profile;
    private Panel panel;
    private UsbManager manager;
    private UsbDevice target;
    private TextView status, position;
    private Button action, open, save;
    private LinearLayout replay, bar, choices;
    private SeekBar seek;
    private Trip trip;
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
        open=panel.button("",()->{
            if(step==Step.IDLE) choose(); else if(capture!=null) stopCapture(); else idle("Подготовка отменена");
        });
        choices.addView(action,new LinearLayout.LayoutParams(0,-1,1.4f));
        choices.addView(open,panel.part(8));
        root.addView(choices,panel.full(46,0));
        replay=panel.line();
        position=panel.label("",13,Panel.MUTED);position.setTypeface(android.graphics.Typeface.MONOSPACE);replay.addView(position,new LinearLayout.LayoutParams(-2,-1));
        seek=new SeekBar(this);
        seek.setProgressTintList(ColorStateList.valueOf(Panel.GREEN));
        seek.setThumbTintList(ColorStateList.valueOf(Panel.GREEN));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(Panel.EDGE));
        replay.addView(seek,panel.part(8));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
            public void onProgressChanged(SeekBar bar,int progress,boolean user) { if(trip!=null) display(progress); }
        });
        replay.setVisibility(View.GONE);
        root.addView(replay,panel.full(44,3));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,0,1);
        lp.topMargin=panel.dp(8);root.addView(panel,lp);
        setContentView(root); compact(getResources().getConfiguration());
        IntentFilter filter=new IntentFilter(ACCESS);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if(Build.VERSION.SDK_INT>=33) registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver,filter);
        idle("Подключи KKL по USB или открой запись поездки");
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        compact(config);
    }

    private void compact(Configuration config) {
        boolean small=config.screenHeightDp<500;
        bar.setVisibility(small && save.getVisibility()!=View.VISIBLE ? View.GONE:View.VISIBLE);
        status.getLayoutParams().height=panel.dp(small?26:42);
        replay.getLayoutParams().height=panel.dp(small?32:44);
        choices.requestLayout();
    }

    private void controls(Step next,String text,String message) {
        step=next;action.setText(text);
        action.setEnabled(next==Step.IDLE || next==Step.OFF || next==Step.ON);
        action.setAlpha(action.isEnabled()?1:.6f);
        open.setText(next==Step.IDLE?"Открыть ZIP":capture==null?"Отмена":"Стоп");
        open.setEnabled(next!=Step.FILE && next!=Step.STOPPING);
        save.setEnabled(next==Step.IDLE);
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
        save.setVisibility(archives().length==0?View.GONE:View.VISIBLE);
        compact(getResources().getConfiguration());
        if(trip!=null) {
            status.setText("Архив · "+message);
            replay.setVisibility(View.VISIBLE);
        }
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
        trip=null;replay.setVisibility(View.GONE);panel.show(null);
        controls(Step.OFF,"Зажигание 0","Автомобиль стоит. Заглуши двигатель и выключи зажигание.");
    }

    private void begin() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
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
                status.setTextColor(Panel.GREEN);status.setText("Поток B5252S · запись");
            });}
            public void done(String text) {runOnUiThread(()->{if(!isDestroyed())idle(text);});}
        },manager,target,logs,profile);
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

    private void choose() {
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        startActivityForResult(i,IMPORT);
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

    private void display(int index) {
        panel.show(trip.frames.get(index));
        long seconds=trip.times.get(index)/1000;
        position.setText(String.format(Locale.US,"%02d:%02d",seconds/60,seconds%60));
    }

    private void copy(InputStream src,OutputStream dst,boolean limit) throws IOException {
        try(InputStream in=src;OutputStream out=dst) {
            if(in==null || out==null) throw new IOException("Нет доступа к файлу");
            byte[] buffer=new byte[32768];long total=0;
            for(int n;(n=in.read(buffer))>0;) {
                if(limit && (total+=n)>64L*1024*1024) throw new IOException("ZIP больше 64 МБ");
                out.write(buffer,0,n);
            }
        }
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK || data==null || data.getData()==null) return;
        Uri uri=data.getData();
        controls(Step.FILE,"Файл…",request==EXPORT?"Сохранение ZIP":"Разбор поездки");
        worker.execute(()->{
            try {
                if(request==EXPORT) {
                    copy(new FileInputStream(selected),getContentResolver().openOutputStream(uri),false);
                    runOnUiThread(()->idle("ZIP экспортирован"));
                } else {
                    File file=File.createTempFile("trip",".zip",getCacheDir());
                    try {
                        copy(getContentResolver().openInputStream(uri),new FileOutputStream(file),true);
                        Trip loaded=Trip.open(file);
                        runOnUiThread(()->{
                            if(isDestroyed()) return;
                            trip=loaded;
                            seek.setMax(loaded.frames.size()-1);seek.setProgress(0);
                            display(0);idle(loaded.frames.size()+" кадров");
                        });
                    } finally {file.delete();}
                }
            } catch(Exception ex) {runOnUiThread(()->idle("Ошибка файла · "+ex.getMessage()));}
        });
    }
}
