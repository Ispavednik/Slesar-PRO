package ru.tehnolog.ceh;

import android.Manifest;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import java.util.ArrayList;

@CapacitorPlugin(name="TechnoSpeech",permissions={@Permission(alias="microphone",strings={Manifest.permission.RECORD_AUDIO})})
public class TechnoSpeech extends Plugin {
    private final Handler ui=new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private String activeId,partial="";
    private final StringBuilder committed=new StringBuilder();
    private boolean stopping=false,continuous=true;
    private Runnable timeout,restartTask;
    @PluginMethod public void start(PluginCall call){
        if(getPermissionState("microphone")!=PermissionState.GRANTED){
            requestPermissionForAlias("microphone",call,"permissionResult");
        }else begin(call);
    }
    @PermissionCallback private void permissionResult(PluginCall call){
        if(getPermissionState("microphone")!=PermissionState.GRANTED){call.reject("Нет разрешения на микрофон");return;}
        begin(call);
    }
    private Intent makeIntent(){
        Intent intent=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE,"ru-RU");
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,1);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,10000L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,10000L);
        return intent;
    }
    private String combined(String tail){
        String a=committed.toString().trim(),b=tail==null?"":tail.trim();
        if(a.isEmpty())return b;
        if(b.isEmpty())return a;
        return a+" "+b;
    }
    private void appendCommitted(String chunk){
        String c=chunk==null?"":chunk.trim();
        if(c.isEmpty())return;
        if(committed.length()>0)committed.append(' ');
        committed.append(c);
    }
    private void destroyRecognizer(){
        SpeechRecognizer old=recognizer;recognizer=null;
        if(old!=null){try{old.cancel();}catch(Exception ignored){}try{old.destroy();}catch(Exception ignored){}}
    }
    private void startListeningSegment(String id){
        if(!id.equals(activeId)||stopping)return;
        destroyRecognizer();
        try{
            recognizer=SpeechRecognizer.createSpeechRecognizer(getContext());
            recognizer.setRecognitionListener(new RecognitionListener(){
                @Override public void onReadyForSpeech(Bundle b){}
                @Override public void onBeginningOfSpeech(){}
                @Override public void onRmsChanged(float rms){}
                @Override public void onBufferReceived(byte[] b){}
                @Override public void onEndOfSpeech(){}
                @Override public void onError(int error){
                    if(!id.equals(activeId))return;
                    if(stopping){
                        appendCommitted(partial);partial="";
                        finish(id,"final",committed.toString().trim(),"");
                        return;
                    }
                    boolean pauseErr=error==SpeechRecognizer.ERROR_NO_MATCH
                        ||error==SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        ||error==SpeechRecognizer.ERROR_RECOGNIZER_BUSY;
                    if(continuous&&pauseErr){
                        if(!partial.isEmpty()){appendCommitted(partial);partial="";emit(id,"partial",committed.toString().trim(),"");}
                        scheduleRestart(id);
                        return;
                    }
                    finish(id,"error",combined(partial),"Распознавание прервано (код "+error+")");
                }
                @Override public void onResults(Bundle b){
                    if(!id.equals(activeId))return;
                    String value=first(b);
                    String chunk=value.isEmpty()?partial:value;
                    partial="";
                    appendCommitted(chunk);
                    String full=committed.toString().trim();
                    if(stopping||!continuous){
                        finish(id,"final",full,"");
                    }else{
                        if(!full.isEmpty())emit(id,"partial",full,"");
                        scheduleRestart(id);
                    }
                }
                @Override public void onPartialResults(Bundle b){
                    if(!id.equals(activeId))return;
                    String value=first(b);
                    if(!value.isEmpty()){partial=value;emit(id,"partial",combined(partial),"");}
                }
                @Override public void onEvent(int type,Bundle b){}
            });
            recognizer.startListening(makeIntent());
        }catch(Exception e){
            finish(id,"error",combined(partial),"Не удалось запустить распознавание");
        }
    }
    private void scheduleRestart(String id){
        if(!id.equals(activeId)||stopping)return;
        if(restartTask!=null)ui.removeCallbacks(restartTask);
        destroyRecognizer();
        restartTask=()->{restartTask=null;startListeningSegment(id);};
        ui.postDelayed(restartTask,180);
    }
    private void begin(PluginCall call){
        ui.post(()->{
            String id=call.getString("sessionId");
            if(id==null||id.length()>80||id.isEmpty()){call.reject("Некорректная сессия");return;}
            if(activeId!=null){call.reject("Распознавание уже выполняется");return;}
            if(!SpeechRecognizer.isRecognitionAvailable(getContext())){call.reject("На телефоне нет службы распознавания речи");return;}
            try{
                activeId=id;partial="";committed.setLength(0);stopping=false;
                continuous=Boolean.TRUE.equals(call.getBoolean("continuous",true));
                startListeningSegment(id);
                if(!id.equals(activeId)){call.reject("Не удалось запустить распознавание");return;}
                timeout=()->finish(id,"final",combined(partial),"");ui.postDelayed(timeout,900000);
                call.resolve();
            }catch(Exception e){finish(id,"error",combined(partial),"Не удалось запустить распознавание");call.reject("Не удалось запустить распознавание");}
        });
    }
    private String first(Bundle b){
        ArrayList<String> items=b==null?null:b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return items==null||items.isEmpty()||items.get(0)==null?"":items.get(0).trim();
    }
    private void emit(String id,String type,String text,String error){
        JSObject event=new JSObject();event.put("sessionId",id);event.put("type",type);event.put("text",text);event.put("error",error);
        notifyListeners("speechEvent",event);
    }
    private void finish(String id,String type,String text,String error){
        if(!id.equals(activeId))return;
        if(timeout!=null){ui.removeCallbacks(timeout);timeout=null;}
        if(restartTask!=null){ui.removeCallbacks(restartTask);restartTask=null;}
        activeId=null;stopping=false;partial="";committed.setLength(0);
        destroyRecognizer();
        emit(id,type,text,error);
    }
    @PluginMethod public void stop(PluginCall call){
        ui.post(()->{
            String id=call.getString("sessionId");
            if(id==null||!id.equals(activeId)){call.reject("Запись уже завершена");return;}
            if(stopping){call.resolve();return;}
            stopping=true;
            if(restartTask!=null){ui.removeCallbacks(restartTask);restartTask=null;}
            if(recognizer==null){
                finish(id,"final",combined(partial),"");
                call.resolve();
                return;
            }
            if(timeout!=null)ui.removeCallbacks(timeout);
            timeout=()->finish(id,"final",combined(partial),"");ui.postDelayed(timeout,1800);
            try{recognizer.stopListening();call.resolve();}catch(Exception e){finish(id,"final",combined(partial),"");call.resolve();}
        });
    }
    @PluginMethod public void cancel(PluginCall call){
        ui.post(()->{String id=call.getString("sessionId");if(id!=null&&id.equals(activeId))finish(id,"error",combined(partial),"Запись остановлена");call.resolve();});
    }
    @Override protected void handleOnPause(){ui.post(()->{if(activeId!=null)finish(activeId,"final",combined(partial),"");});}
    @Override protected void handleOnDestroy(){ui.post(()->{if(activeId!=null)finish(activeId,"error",combined(partial),"Запись остановлена");});}
}
