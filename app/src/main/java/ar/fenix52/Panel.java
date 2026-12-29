package ar.fenix52;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import java.util.*;

final class Panel extends LinearLayout {
    static final int BG=0xff0d0d0d, CARD=0xff1b1b1b, TEXT=0xfffafafa, MUTED=0xffbdbdbd,
        EDGE=0xff323232, GREEN=0xff9cdda8, GOLD=0xffffd382;
    private final Profile profile;
    private byte[] frame;
    private final Gauge[] gauges = new Gauge[4];
    private final String[] ids={"rpm","field_39","coolant_c","intake_c"};
    private final String[][] groups={
        {"field_88","battery_v","idle_target_rpm","iac_pwm_percent","map_A_kpa","tps_signal_v","inject_ms","ignition_deg","field_87","fan_state"},
        {"field_87","lambda_signal_v","heater_command","heater_feedback","lambda_regulator","additive_adaptation","multiplicative_adaptation","field_81","field_82","field_83","field_84","field_89"},
        {"rpm","idle_target_rpm","idle_adaptation","iac_pwm_percent","throttle_load_flags","field_74","tps_signal_v","inject_ms","map_A_kpa"},
        {"ignition_deg","knock_0","knock_4","field_88","pulse_inputs_b"},
        {"coolant_c","intake_c","ecu_temp_c","battery_v","baro_A_kpa","fan_commands","fan_summary","fan_state","field_34","egr_command","external_inputs","service_inputs_a","pulse_inputs_a","service_inputs_b","field_86","field_91"},
        {"stored","conditions"}
    };
    private final String[] tabs={"Обзор","Смесь","ХХ","Зажигание","Входы","Ошибки"};
    private final Button[] buttons=new Button[tabs.length];
    private final LinkedHashMap<String,TextView> rows=new LinkedHashMap<>();
    private final ScrollView details;
    private final LinearLayout body, instruments, strip;
    private final HorizontalScrollView tabScroll;
    private final LinearLayout[] pairs=new LinearLayout[2];

    int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    GradientDrawable box(int color,int stroke) {
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color); bg.setCornerRadius(dp(10)); bg.setStroke(dp(1),stroke);
        return bg;
    }
    TextView label(String s,int size,int color) {
        TextView t=new TextView(getContext());t.setText(s);t.setTextColor(color);
        t.setTextSize(size);t.setGravity(Gravity.CENTER_VERTICAL);t.setIncludeFontPadding(false);
        return t;
    }
    Button button(String s,Runnable click) {
        Button b=new Button(getContext());
        b.setAllCaps(false);b.setText(s);b.setTextSize(14);b.setTextColor(TEXT);
        b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(dp(10),0,dp(10),0);
        b.setBackground(box(CARD,EDGE));b.setStateListAnimator(null);
        b.setOnClickListener(v->click.run());
        return b;
    }
    LinearLayout line() { return new LinearLayout(getContext()); }
    LayoutParams part(int gap) {
        LayoutParams lp=new LayoutParams(0,-1,1f);lp.leftMargin=dp(gap);return lp;
    }
    LayoutParams full(int height,int gap) {
        LayoutParams lp=new LayoutParams(-1,height<0?height:dp(height));lp.topMargin=dp(gap);return lp;
    }
    Panel(Context c,Profile p) {
        super(c);profile=p;setOrientation(VERTICAL);
        instruments=line(); strip=line();
        body=line();body.setOrientation(VERTICAL);
        String[] titles={"Обороты","Скорость","Охлаждение","Впуск"};
        int[] min={0,0,-40,-40}, max={8000,260,140,120};
        for(int i=0;i<4;i++) {
            if(i%2==0) pairs[i/2]=line();
            Gauge gauge=new Gauge(c,i,titles[i],min[i],max[i]);
            pairs[i/2].addView(gauge,part(i%2==0?0:8));gauges[i]=gauge;
        }
        for(LinearLayout pair:pairs) instruments.addView(pair);
        addView(instruments);
        tabScroll=new HorizontalScrollView(c);
        tabScroll.setHorizontalScrollBarEnabled(false);tabScroll.addView(strip);
        for(int i=0;i<tabs.length;i++) {
            int tab=i;
            Button b=button(tabs[i],()->select(tab));buttons[i]=b;
            b.setTextSize(13);b.setPadding(dp(8),0,dp(8),0);
            LayoutParams lp=new LayoutParams(-2,-1);lp.leftMargin=dp(i==0?0:4);
            strip.addView(b,lp);
        }
        addView(tabScroll,full(44,8));
        details=new ScrollView(c);details.setVerticalScrollBarEnabled(false);
        details.addView(body);addView(details,new LayoutParams(-1,0,1f));
        select(0);
    }

    @Override protected void onMeasure(int width,int height) {
        int w=MeasureSpec.getSize(width),h=MeasureSpec.getSize(height);
        boolean wide=w>=dp(570) || h<dp(390);
        int card=Math.min(dp(155),Math.min((int)(h*(wide?.45:.26)),w/(wide?4:2)));
        instruments.setOrientation(wide?HORIZONTAL:VERTICAL);
        instruments.getLayoutParams().height=wide?card:2*card+dp(8);
        for(int i=0;i<2;i++) {
            LayoutParams lp=(LayoutParams)pairs[i].getLayoutParams();
            lp.width=wide?0:-1;lp.height=wide?-1:0;lp.weight=1;
            lp.leftMargin=wide?i*dp(8):0;lp.topMargin=wide?0:i*dp(8);
        }
        super.onMeasure(width,height);
    }

    void select(int tab) {
        for(int i=0;i<tabs.length;i++) {
            buttons[i].setBackground(box(i==tab?0xff343434:BG,i==tab?0xff666666:BG));
            buttons[i].setTextColor(i==tab?TEXT:MUTED);
        }
        body.removeAllViews();rows.clear();
        for(String key:groups[tab]) {
            String title=key.equals("stored")?"Сохранены":key.equals("conditions")?"Флаги условий":
                    profile.fields.get(key).optString("name");
            LinearLayout line=line();
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setMinimumHeight(dp(43));
            line.setPadding(dp(6),dp(8),dp(6),dp(8));
            TextView name=label(title,13,MUTED),value=label("⋯",14,TEXT);
            if(tab==5) {
                line.setOrientation(VERTICAL);name.setTextColor(GOLD);
                line.addView(name,full(-2,0));line.addView(value,full(-2,6));
            } else {
                line.addView(name,new LayoutParams(0,-2,1));
                value.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
                line.addView(value,new LayoutParams(0,-2,1.2f));
            }
            rows.put(key,value);
            body.addView(line,full(-2,0));
            View rule=new View(getContext());rule.setBackgroundColor(EDGE);body.addView(rule,new LayoutParams(-1,1));
        }
        details.scrollTo(0,0);
        updateRows();
    }

    void show(byte[] bytes) {
        frame=bytes;
        for(Gauge gauge:gauges) gauge.invalidate();
        updateRows();
    }

    private void updateRows() {
        for(Map.Entry<String,TextView> item:rows.entrySet()) {
            String key=item.getKey(),s="⋯";
            if(frame!=null) {
                if(key.equals("stored") || key.equals("conditions")) s=profile.errors(frame,key.equals("stored"));
                else s=profile.text(key,frame);
            }
            if(!s.contentEquals(item.getValue().getText())) item.getValue().setText(s);
        }
    }

    private final class Gauge extends View {
        final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        final String title,id;
        final int min,max,index;
        Gauge(Context c,int index,String title,int min,int max) {
            super(c);this.index=index;this.title=title;this.min=min;this.max=max;id=ids[index];
            setBackground(box(CARD,EDGE));
        }
        void drawLabel(Canvas c,String text,float x,float y,int size,int color,boolean bold) {
            ink.setColor(color);ink.setTextSize(size);ink.setStyle(Paint.Style.FILL);
            ink.setTextAlign(Paint.Align.CENTER);ink.setFakeBoldText(bold);c.drawText(text,x,y,ink);
        }
        protected void onDraw(Canvas c) {
            float cx=getWidth()/2f, h=getHeight();
            boolean tiny=h<dp(93) || getWidth()<dp(106);
            float r=Math.min(cx-dp(9),(h-dp(32))/1.76f);
            float cy=dp(26)+r;
            float fill=frame==null?0:Math.max(0,Math.min(1,(float)((profile.value(id,frame)-min)/(max-min))));
            boolean sub=frame!=null && profile.substituted(id,frame);
            int accent=index==2?GOLD:GREEN;
            String value=frame==null?"···":profile.number(id,frame);
            String unit=profile.fields.get(id).optString("unit");
            if(!tiny) {
                ink.setStrokeWidth(Math.max(2,r*.045f));
                for(int i=0;i<54;i++) {
                    double angle=Math.toRadians(142+i*256.0/53);
                    float x=(float)Math.cos(angle)*r,y=(float)Math.sin(angle)*r;
                    ink.setColor(i<Math.round(fill*54)?accent:0xff393939);
                    c.drawLine(cx+x*.89f,cy+y*.89f,cx+x,cy+y,ink);
                }
            } else cy=h*.60f;
            drawLabel(c,title,cx,Math.min(h*.26f,dp(17)),dp(tiny?10:13),TEXT,true);
            drawLabel(c,value,cx,cy,Math.max(dp(14),Math.min((int)(cx*.54),tiny?dp(18):(int)(r*.57))),TEXT,false);
            drawLabel(c,sub?"подстановка":unit,cx,cy+Math.min(dp(18),h*.22f),dp(11),sub?GOLD:MUTED,false);
        }
    }
}
