package com.local.translator;

import android.app.Activity;
import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;
import java.util.ArrayDeque;
import android.widget.*;
import com.google.mlkit.nl.translate.*;
import com.google.mlkit.common.model.RemoteModelManager;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.SpeechService;
import org.vosk.android.RecognitionListener;
import org.vosk.android.StorageService;

public class MainActivity extends Activity {
    Translator pt, zh;
    Model speechModel;
    Recognizer recognizer;
    SpeechService speech;
    boolean reverse, running, loading, ready, destroyed;
    int generation;
    TextView status, direction, output, history;
    EditText input;
    Button start;
    AppUpdater updater;
    // Keep only the newest provisional request; committed sentences are never displaced.
    private final Handler uiHandler=new Handler(Looper.getMainLooper());
    private final ArrayDeque<TranslationJob> finalJobs=new ArrayDeque<>();
    private final LruCache<String,String> translationCache=new LruCache<>(64);
    private TranslationJob pendingPreview;
    private boolean translating;
    private long nextSequence, displayedSequence, lastPreviewStart;
    private int utterance;
    private String lastPartial="", lastOutput="";
    private final Runnable pumpLater=()->pumpTranslations();
    private static final long PREVIEW_INTERVAL_MS=350;
    private static final class TranslationJob {
        final String text; final boolean reverse, preview; final int session, utterance; final long sequence;
        TranslationJob(String text,boolean reverse,boolean preview,int session,int utterance,long sequence){this.text=text;this.reverse=reverse;this.preview=preview;this.session=session;this.utterance=utterance;this.sequence=sequence;}
        String key(){return (reverse?"zh:":"pt:")+text;}
    }
    TextView label(LinearLayout l,String s,int size) {
        TextView t=new TextView(this); t.setText(s); t.setTextSize(size); t.setPadding(0,12,0,12); l.addView(t); return t;
    }
    Button button(LinearLayout l,String s,Runnable r) {
        Button b=new Button(this); b.setText(s); l.addView(b); b.setOnClickListener(v->r.run()); return b;
    }
    Translator make(String a,String b) {
        return Translation.getClient(new TranslatorOptions.Builder().setSourceLanguage(a).setTargetLanguage(b).build());
    }
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        pt=make(TranslateLanguage.PORTUGUESE,TranslateLanguage.CHINESE);
        zh=make(TranslateLanguage.CHINESE,TranslateLanguage.PORTUGUESE);
        ScrollView sc=new ScrollView(this);
        LinearLayout l=new LinearLayout(this); l.setOrientation(1); l.setPadding(24,24,24,24); sc.addView(l); setContentView(sc);
        label(l,"中葡离线翻译 V"+BuildConfig.VERSION_NAME,26);
        updater=new AppUpdater(this);
        button(l,"检查更新",()->updater.check(true));
        status=label(l,"本地语音引擎已内置；正在检查文字翻译模型",15);
        direction=label(l,"巴西葡语 → 中文",20);
        button(l,"切换语言方向",()->{stop(); reverse=!reverse; direction.setText(reverse?"中文 → 巴西葡语":"巴西葡语 → 中文");});
        button(l,"下载或检查离线文字翻译模型",()->prepareTranslation());
        label(l,"语音模型已随 APP 安装；边说边译，停顿后自动校正",14);
        start=button(l,"开始本地语音翻译",()->{if(running||loading)stop();else begin();});
        label(l,"原文（也可手动输入）",16); input=new EditText(this); input.setMinLines(2); l.addView(input);
        button(l,"翻译文本",()->translate(input.getText().toString(),reverse));
        label(l,"翻译结果（实时预译可能随语句调整）",16); output=label(l,"",24);
        button(l,"复制翻译",()->((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("translation",lastOutput)));
        label(l,"本次会话记录",16); history=label(l,"",16); button(l,"清空记录",()->history.setText(""));
        checkTranslation();
        updater.check(false);
    }
    void checkTranslation() {
        RemoteModelManager manager=RemoteModelManager.getInstance();
        manager.isModelDownloaded(new TranslateRemoteModel.Builder(TranslateLanguage.PORTUGUESE).build())
            .addOnSuccessListener(p->manager.isModelDownloaded(new TranslateRemoteModel.Builder(TranslateLanguage.CHINESE).build())
                .addOnSuccessListener(c->{if(destroyed)return; ready=p&&c; if(!running&&!loading)status.setText(ready?"离线翻译模型已就绪":"首次使用请联网下载文字翻译模型");})
                .addOnFailureListener(e->{if(!destroyed)status.setText("请点击检查离线文字翻译模型");}))
            .addOnFailureListener(e->{if(!destroyed)status.setText("请点击检查离线文字翻译模型");});
    }
    void prepareTranslation(){
        status.setText("正在准备文字翻译模型…");
        pt.downloadModelIfNeeded().addOnSuccessListener(x->zh.downloadModelIfNeeded()
          .addOnSuccessListener(y->{if(!destroyed){ready=true;status.setText("文字翻译模型已就绪，可关闭网络");}})
          .addOnFailureListener(e->{if(!destroyed)status.setText("模型准备失败："+e.getMessage());}))
          .addOnFailureListener(e->{if(!destroyed)status.setText("模型准备失败："+e.getMessage());});
    }
    void begin(){
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},1);return;
        }
        final int session=++generation; final boolean r=reverse;
        loading=true; start.setText("取消加载"); status.setText("正在加载内置"+(r?"中文":"巴西葡语")+"语音模型…");
        String asset=r?"vosk-model-small-cn-0.22":"vosk-model-small-pt-0.3";
        StorageService.unpack(this,asset,"speech-"+(r?"zh":"pt"),
          model->{
            if(destroyed||session!=generation){model.close();return;}
            speechModel=model;
            try {
                recognizer=new Recognizer(model,16000.0f);
                speech=new SpeechService(recognizer,16000.0f);
                loading=false;running=true; start.setText("停止语音翻译");
                status.setText(ready?"本地离线聆听中…":"本地离线聆听中；文字翻译模型尚未准备");
                if(!speech.startListening(new RecognitionListener(){
                    public void onPartialResult(String json){if(active(session))preview(read(json,"partial"),r); }
                    public void onResult(String json){if(active(session))accept(json,r);}
                    public void onFinalResult(String json){if(active(session))accept(json,r);}
                    public void onError(Exception e){if(active(session)){stop();status.setText("本地录音或识别失败："+e.getMessage());}}
                    public void onTimeout(){if(active(session))stop();}
                })){stop();status.setText("本地语音引擎未能开始录音");}
            }catch(Exception | LinkageError e){stop();status.setText("本地语音引擎启动失败："+e.getMessage());}
          },
          e->{if(!destroyed&&session==generation){stop();status.setText("内置语音模型加载失败："+e.getMessage());}});
    }
    boolean active(int session){return !destroyed&&running&&session==generation;}
    String read(String json,String key){try{return new JSONObject(json).optString(key,"").trim();}catch(Exception e){return "";}}
    void preview(String text,boolean r){
        if(text.isEmpty()||text.equals(lastPartial))return;
        lastPartial=text;
        if(!text.contentEquals(input.getText()))input.setText(text);
        if(!ready)return;
        // Avoid translating a lone Latin letter or a single provisional Chinese character.
        if(text.codePointCount(0,text.length())<2)return;
        pendingPreview=new TranslationJob(text,r,true,generation,utterance,++nextSequence);
        pumpTranslations();
    }
    void accept(String json,boolean r){
        String text=read(json,"text");
        pendingPreview=null; lastPartial=""; utterance++;
        uiHandler.removeCallbacks(pumpLater);
        if(!text.isEmpty()){
            if(!text.contentEquals(input.getText()))input.setText(text);
            translate(text,r);
        }else pumpTranslations();
    }
    void translate(String s,boolean r){
        s=s.trim();
        if(s.isEmpty())return;
        if(!ready){status.setText("语音已识别；请先下载文字翻译模型");return;}
        pendingPreview=null;
        uiHandler.removeCallbacks(pumpLater);
        finalJobs.addLast(new TranslationJob(s,r,false,generation,utterance,++nextSequence));
        pumpTranslations();
    }
    void pumpTranslations(){
        if(destroyed||translating||!ready)return;
        uiHandler.removeCallbacks(pumpLater);
        TranslationJob job=finalJobs.pollFirst();
        if(job==null){
            if(pendingPreview==null)return;
            long delay=PREVIEW_INTERVAL_MS-(SystemClock.elapsedRealtime()-lastPreviewStart);
            if(delay>0){uiHandler.postDelayed(pumpLater,delay);return;}
            job=pendingPreview;pendingPreview=null;
            lastPreviewStart=SystemClock.elapsedRealtime();
        }
        final TranslationJob current=job;
        if(current.session!=generation){uiHandler.post(pumpLater);return;}
        String cached=translationCache.get(current.key());
        if(cached!=null){showTranslation(current,cached);uiHandler.post(pumpLater);return;}
        translating=true;
        (current.reverse?zh:pt).translate(current.text)
            .addOnSuccessListener(t->{
                translating=false;
                if(!destroyed){translationCache.put(current.key(),t);showTranslation(current,t);pumpTranslations();}
            })
            .addOnFailureListener(e->{
                translating=false;
                if(!destroyed){if(current.session==generation&&!current.preview)status.setText("翻译失败："+e.getMessage());pumpTranslations();}
            });
    }
    void showTranslation(TranslationJob job,String translated){
        if(destroyed||job.session!=generation)return;
        if(job.preview&&job.utterance!=utterance)return;
        if(job.sequence>=displayedSequence){
            displayedSequence=job.sequence;
            lastOutput=translated;
            output.setText(job.preview?"实时预译：\n"+translated:translated);
        }
        if(!job.preview){
            history.append(job.text+"\n"+translated+"\n────────\n");
            // Limit redraw cost for long meetings; retain the newest conversation text.
            CharSequence content=history.getText();
            if(content.length()>24000){
                int boundary=content.toString().indexOf("────────\n",content.length()-20000);
                if(boundary>=0)history.setText(content.subSequence(boundary+9,content.length()));
            }
        }
    }
    void stop(){
        running=false;loading=false;generation++;
        pendingPreview=null;finalJobs.clear();lastPartial="";utterance++;
        uiHandler.removeCallbacks(pumpLater);
        if(speech!=null){speech.stop();speech.shutdown();speech=null;}
        if(recognizer!=null){recognizer.close();recognizer=null;}
        if(speechModel!=null){speechModel.close();speechModel=null;}
        if(start!=null)start.setText("开始本地语音翻译");
        if(status!=null)status.setText("已停止");
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){
        super.onRequestPermissionsResult(code,permissions,results);
        if(code==1&&results.length>0&&results[0]==PackageManager.PERMISSION_GRANTED)begin();
        else if(code==1)status.setText("请授权麦克风后重试");
    }
    @Override protected void onResume(){super.onResume();if(updater!=null)updater.resume();}
    @Override protected void onPause(){super.onPause();stop();}
    @Override protected void onDestroy(){destroyed=true;stop();pt.close();zh.close();super.onDestroy();}
}
