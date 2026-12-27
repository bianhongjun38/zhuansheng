package com.zsb.plan;

import android.app.Activity;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.EditText;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** App-owned presentation for WebView JavaScript questions. This class does
 * not grant permissions, choose files, expand web origins or alter website data.
 * A hidden read-only WebView always cancels unexpected prompts.
 */
final class AtlasChrome extends WebChromeClient {
    private final Activity activity;
    private final String label;
    private final boolean interactive;
    private Pending pending;
    private AtlasDialog dialog;
    private boolean closed;

    private AtlasChrome(Activity activity,String label,boolean interactive) {
        this.activity=activity;this.label=label==null?"页面":label;
        this.interactive=interactive;
    }

    static AtlasChrome attach(WebView web,Activity activity,String label,boolean interactive) {
        AtlasChrome client=new AtlasChrome(activity,label,interactive);
        web.setWebChromeClient(client);
        web.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            @Override public void onViewAttachedToWindow(View v){}
            @Override public void onViewDetachedFromWindow(View v){client.close();}
        });
        return client;
    }

    private static final class Pending {
        private final JsResult result;
        private final AtomicBoolean finished=new AtomicBoolean(false);
        Pending(JsResult result){this.result=result;}
        void confirm(String input) {
            if(!finished.compareAndSet(false,true))return;
            if(result instanceof JsPromptResult)((JsPromptResult)result).confirm(input==null?"":input);
            else result.confirm();
        }
        void cancel(){if(finished.compareAndSet(false,true))result.cancel();}
    }
    private static String readable(String message) {
        if(message==null)return "";
        if(message.length()<=4000)return message;
        return message.substring(0,4000)+"\n（后续内容过长，已截断；可取消返回。）";
    }
    private static boolean destructive(String message) {
        String s=message==null?"":message.toLowerCase(Locale.ROOT);
        return s.contains("清空")||s.contains("删除")||s.contains("重置")
                ||s.contains("移除")||s.contains("不可恢复")||s.contains("delete")
                ||s.contains("reset")||s.contains("clear")||s.contains("erase")||s.contains("remove");
    }
    private boolean active() {
        return interactive&&!closed&&activity!=null&&!activity.isFinishing()&&!activity.isDestroyed();
    }
    private void cancelCurrent(){
        Pending old=pending;AtlasDialog shown=dialog;
        pending=null;dialog=null;
        if(old!=null)old.cancel();
        if(shown!=null&&shown.isShowing())shown.dismiss();
    }
    /** Explicit close and view detach both cancel pending requests, exactly once. */
    void close() {
        if(activity==null){closed=true;cancelCurrent();return;}
        activity.runOnUiThread(()->{closed=true;cancelCurrent();});
    }

    private enum Kind { ALERT, CONFIRM, PROMPT, LEAVE }
    private boolean present(String message,String defaultValue,JsResult result,Kind kind) {
        Pending question=new Pending(result);
        if(!active()){question.cancel();return true;}
        activity.runOnUiThread(()->{
            if(!active()){question.cancel();return;}
            cancelCurrent();
            pending=question;
            boolean danger=kind==Kind.CONFIRM&&destructive(message);
            boolean night=(activity.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            String title=kind==Kind.ALERT?label+"提示":kind==Kind.PROMPT?label+"输入":
                    kind==Kind.LEAVE?"离开当前页面？":label+"确认";
            AtlasDialog.Builder builder=new AtlasDialog.Builder(activity).setTitle(title)
                    .setMessage(readable(message)).setDestructive(danger).setDark(night)
                    .setCancelable(true);
            final EditText field;
            if(kind==Kind.PROMPT){
                field=new EditText(activity);
                field.setSingleLine(false);
                field.setMaxLines(4);
                field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);
                field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4096)});
                field.setText(defaultValue==null?"":defaultValue.substring(0,Math.min(4096,defaultValue.length())));
                field.setContentDescription("页面输入");
                field.setTextColor(night?StudyUI.NIGHT_TEXT:StudyUI.TEXT);
                field.setHintTextColor(night?StudyUI.NIGHT_MUTED:StudyUI.MUTED);
                int gutter=StudyUI.dp(activity,12);
                field.setPadding(gutter,gutter,gutter,gutter);
                field.setBackground(StudyUI.round(activity,night?StudyUI.NIGHT_RAISED:StudyUI.RAISED,14,
                        night?StudyUI.NIGHT_LINE:StudyUI.LINE));
                builder.setView(field);
            }else field=null;
            if(kind!=Kind.ALERT)builder.setNegativeButton(kind==Kind.LEAVE?"留在页面":"取消",(d,w)->question.cancel());
            builder.setPositiveButton(kind==Kind.LEAVE?"离开页面":"确定",
                    (d,w)->question.confirm(field==null?null:field.getText().toString()));
            AtlasDialog shown=builder.create();
            dialog=shown;
            shown.setOnDismissListener(d->{
                // Back, outside touch, app/host close and element detach are not consent.
                question.cancel();
                if(pending==question){pending=null;dialog=null;}
            });
            try{
                shown.show();
                if(!shown.isShowing()){
                    question.cancel();
                    if(pending==question){pending=null;dialog=null;}
                }
            }catch(RuntimeException error){
                question.cancel();
                if(pending==question){pending=null;dialog=null;}
            }
        });
        return true;
    }

    @Override public boolean onJsAlert(WebView v,String url,String message,JsResult result) {
        return present(message,null,result,Kind.ALERT);
    }
    @Override public boolean onJsConfirm(WebView v,String url,String message,JsResult result) {
        return present(message,null,result,Kind.CONFIRM);
    }
    @Override public boolean onJsPrompt(WebView v,String url,String message,String defaultValue,JsPromptResult result) {
        return present(message,defaultValue,result,Kind.PROMPT);
    }
    @Override public boolean onJsBeforeUnload(WebView v,String url,String message,JsResult result) {
        return present(message,null,result,Kind.LEAVE);
    }
}
