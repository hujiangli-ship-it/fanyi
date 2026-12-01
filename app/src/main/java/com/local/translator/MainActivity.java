package com.local.translator;

import android.app.Activity;
import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Bundle;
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
        label(l,"语音模型已随 APP 安装，无需系统语音包",14);
        start=button(l,"开始本地语音翻译",()->{if(running||loading)stop();else begin();});
        label(l,"原文（也可手动输入）",16); input=new EditText(this); input.setMinLines(2); l.addView(input);
        button(l,"翻译文本",()->translate(input.getText().toString(),reverse));
        label(l,"翻译结果",16); output=label(l,"",24);
        button(l,"复制翻译",()->((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("translation",output.getText())));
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
                    public void onPartialResult(String json){if(active(session)){String s=read(json,"partial");if(!s.isEmpty())input.setText(s);}}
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
    void accept(String json,boolean r){String s=read(json,"text");if(!s.isEmpty()){input.setText(s);translate(s,r);}}
    void translate(String s,boolean r){
        if(s.trim().isEmpty())return;
        if(!ready){status.setText("语音已识别；请先下载文字翻译模型");return;}
        (r?zh:pt).translate(s).addOnSuccessListener(t->{if(!destroyed){output.setText(t);history.append(s+"\n"+t+"\n────────\n");}})
            .addOnFailureListener(e->{if(!destroyed)status.setText("翻译失败："+e.getMessage());});
    }
    void stop(){
        running=false;loading=false;generation++;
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
