package de.jarvis.offline.inference;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
public class NativeBridge {
    static { System.loadLibrary("jarvis"); }
    native long load(String path,int context,int threads,long[] loadStats);
    native void unload(long handle);
    native void setThreads(long handle,int threads);
    native void cancel();
    native void resetCancel();
    native int generate(long handle,String[] roles,String[] texts,float temp,int limit,boolean fastPrompt,String grammar,int[] promptStats,TokenCallback callback);
    public interface TokenCallback { boolean onBytes(byte[] bytes); }
    public static void main(String[] args) throws Exception {
        NativeBridge bridge=new NativeBridge();
        boolean missing=false;
        try { bridge.load("/nonexistent.gguf",1024,2,new long[2]); } catch(IllegalStateException e) { missing=true; }
        if(!missing) throw new AssertionError("Missing model must fail");
        long[] loadStats = {-1,-1};
        long h=bridge.load(args[0],2048,2,loadStats);
        if(h==0) throw new AssertionError("No handle");
        try {
            bridge.resetCancel();ByteArrayOutputStream out=new ByteArrayOutputStream();
            int[] stats = new int[3];
            if(loadStats[0] < 0 || loadStats[1] < 0) throw new AssertionError("Invalid model load statistics");
            bridge.generate(h,new String[]{"system","user"},new String[]{"You are a helpful assistant. Answer briefly.","Name two colors. 🌍"},0f,32,false,null,stats,(b)->{out.write(b,0,b.length);return true;});
            String answer=out.toString(StandardCharsets.UTF_8);
            if(answer.isBlank()) throw new AssertionError("No tokens generated");
            if(stats[0] <= 0 || stats[1] != 0 || stats[2] < 0) throw new AssertionError("Invalid cold prompt statistics");
            System.out.println("REAL JNI INFERENCE: "+answer);
            bridge.setThreads(h,1);
            bridge.resetCancel();int[] calls={0};
            int cancelled = bridge.generate(h,new String[]{"user"},new String[]{"Count from one to one hundred."},0.7f,256,false,null,new int[3],(b)->{calls[0]++;bridge.cancel();return true;});
            if(cancelled!=2) throw new AssertionError("Wrong cancellation status: "+cancelled);
            if(calls[0]!=1) throw new AssertionError("Cancellation did not stop after first token: "+calls[0]);
            bridge.resetCancel();
            out.reset();
            int limited = bridge.generate(
                h,
                new String[]{"system","user","assistant","user"},
                new String[]{"Answer briefly.","Long conversation. ".repeat(1200),"OK.","Name a color."},
                0f,1,false,null,new int[3],(b)->{out.write(b,0,b.length);return true;}
            );
            if(limited!=1 || out.size()==0) throw new AssertionError("Expected text and limit status after trimming old history");
            bridge.resetCancel();
            int[] fastStats = new int[3];
            bridge.generate(
                h,
                new String[]{"system","user","assistant","user","assistant","user"},
                new String[]{"Answer briefly.","Long conversation. ".repeat(200),"OK.","Name an animal.","Cat.","Name a color."},
                0f,8,true,null,fastStats,b->true
            );
            if(fastStats[0] <= 0 || fastStats[0] >= 256 || fastStats[1] >= fastStats[0]) {
                throw new AssertionError("Fast prompt did not reduce uncached history");
            }
            out.reset();
            int constrained = bridge.generate(
                h,new String[]{"user"},new String[]{"Name a color."},0f,32,false,
                "root ::= \"{\\\"action\\\":\\\"none\\\"}\"",new int[3],
                b->{out.write(b,0,b.length);return true;}
            );
            if(constrained!=0 || !out.toString(StandardCharsets.UTF_8).equals("{\"action\":\"none\"}")) {
                throw new AssertionError("Expected the exact grammar-defined output: "+out);
            }
            System.out.println("PASS: model template, streaming, cancellation, history trimming, token limit, fast prompt, thread update, load and prompt statistics, and grammar-constrained generation");
        } finally { bridge.unload(h); }
    }
}
