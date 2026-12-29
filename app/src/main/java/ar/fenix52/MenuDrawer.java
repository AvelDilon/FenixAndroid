package ar.fenix52;

import android.view.*;
import android.widget.*;
import android.graphics.*;
import android.content.Context;
import java.util.function.IntConsumer;

final class MenuDrawer extends FrameLayout {
    static final String[] names={"Поток параметров двигателя","Ошибки двигателя / ABS / SRS",
        "Проверка механизмов","Коды ошибок","Проверить USB","Экспорт ZIP"};
    private final View dim;
    private final ScrollView sheet;
    private final Panel ui;
    final Button[] items=new Button[names.length];
    boolean visible;
    private float x,y;
    private long start;
    private boolean eligible,consumed;
    MenuDrawer(Context c,View content,Panel ui,IntConsumer go){
        super(c);this.ui=ui;addView(content,new LayoutParams(-1,-1));
        dim=new View(c);dim.setBackgroundColor(0x99000000);
        addView(dim,new LayoutParams(-1,-1));dim.setOnClickListener(v->toggle(false));
        sheet=new ScrollView(c);sheet.setBackgroundColor(0xff141414);
        sheet.setVerticalScrollBarEnabled(false);
        sheet.setOnClickListener(v->{});
        LinearLayout column=ui.line();column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(ui.dp(12),ui.dp(16),ui.dp(12),ui.dp(12));
        sheet.addView(column);
        TextView header=ui.label("   FENIX 5.2     /     B5252S",17,Panel.TEXT);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        column.addView(header,ui.full(54,0));
        for(int i=0;i<names.length;i++){
            int n=i;Button b=ui.button(names[i],()->{toggle(false);go.accept(n);});
            b.setGravity(Gravity.CENTER_VERTICAL);
            items[i]=b;column.addView(b,ui.full(54,i==3?18:4));
        }
        addView(sheet,new LayoutParams(ui.dp(316),-1,Gravity.LEFT));
        sheet.setVisibility(GONE);dim.setVisibility(GONE);select(0);
    }
    void select(int index){
        for(int i=0;i<items.length;i++){
            items[i].setBackground(ui.box(i==index?0xff333333:0xff141414,0x00000000));
            items[i].setTextColor(i==index?Panel.GREEN:Panel.TEXT);
        }
    }
    protected void onMeasure(int w,int h){
        sheet.getLayoutParams().width=Math.min(ui.dp(324),MeasureSpec.getSize(w)-ui.dp(44));
        super.onMeasure(w,h);
    }
    void toggle(boolean show){
        visible=show;sheet.animate().cancel();dim.animate().cancel();
        if(show){
            sheet.setTranslationX(-sheet.getWidth());dim.setAlpha(0);
            sheet.setVisibility(VISIBLE);dim.setVisibility(VISIBLE);
        }
        dim.animate().alpha(show?1:0).setDuration(175).start();
        sheet.animate().translationX(show?0:-sheet.getWidth()).setDuration(185)
            .withEndAction(()->{if(!visible){sheet.setVisibility(GONE);dim.setVisibility(GONE);}}).start();
    }
    private boolean horizontal(View v,int x,int y){
        if(v.getVisibility()!=VISIBLE || !v.getGlobalVisibleRect(hit) || !hit.contains(x,y))return false;
        if(v instanceof HorizontalScrollView || v instanceof SeekBar)return true;
        if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++)
            if(horizontal(g.getChildAt(i),x,y))return true;
        return false;
    }
    private final Rect hit=new Rect();
    public boolean dispatchTouchEvent(MotionEvent e) {
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN)consumed=false;
        if(consumed)return true;
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN){
            x=e.getX();y=e.getY();start=e.getEventTime();
            eligible=visible||!horizontal(getChildAt(0),(int)e.getRawX(),(int)e.getRawY());
        }
        if(e.getPointerCount()>1)eligible=false;
        if(eligible && e.getActionMasked()==MotionEvent.ACTION_MOVE){
            float dx=(e.getX()-x)*(visible?-1:1),dy=Math.abs(e.getY()-y);
            if(dy>ui.dp(24)&&dy>Math.abs(dx))eligible=false;
            if(eligible&&dx>ui.dp(72)&&dx>dy*1.8&&e.getEventTime()-start<700){
                eligible=false;consumed=true;
                MotionEvent cancel=MotionEvent.obtain(e);cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);cancel.recycle();
                toggle(!visible);return true;
            }
        }
        return super.dispatchTouchEvent(e);
    }
    public boolean onTouchEvent(MotionEvent e){return true;}
}
