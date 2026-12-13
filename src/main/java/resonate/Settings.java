package resonate;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;
import resonate.audio.Hrtf;

final class Settings {
    final Properties p=new Properties();
    final Path root=FabricLoader.getInstance().getConfigDir();
    final Hrtf hrtf;
    final float wet,gain,early,edges,late;
    final boolean travel,doppler,betaRange,profileEQ,reflectionGuard;
    final int buffers;
    volatile int mode,quality;
    Settings()throws IOException {
        Files.createDirectories(root);
        Path file=root.resolve("resonate.properties");
        if(Files.notExists(file)){
            try(InputStream template=getClass().getResourceAsStream("/resonate-default.properties")){
                if(template!=null)Files.copy(template,file);
            }
        }
        try(Reader in=Files.newBufferedReader(file,StandardCharsets.UTF_8)){p.load(in);}
        String name=p.getProperty("profile","builtin").trim();
        if(!name.matches("[a-zA-Z0-9._ -]+")||name.contains(".."))throw new IOException("Invalid local HRTF profile");
        hrtf=Hrtf.load(name.equals("builtin")?null:root.resolve(name));
        mode=(int)number("mode",2,0,2);quality=(int)number("quality",2,1,3);
        wet=number("reflections",1,0,2);gain=number("gain",1,0,1);
        early=number("earlyGain",1,0,2);edges=number("edgeGain",1,0,2);late=number("lateGain",1,0,2);
        betaRange=!"inverse".equalsIgnoreCase(p.getProperty("distanceModel","beta").trim());
        profileEQ=Boolean.parseBoolean(p.getProperty("profileEQ","true"));
        reflectionGuard=Boolean.parseBoolean(p.getProperty("reflectionGuard","true"));
        travel=Boolean.parseBoolean(p.getProperty("travel","true"));
        doppler=Boolean.parseBoolean(p.getProperty("doppler","false"));
        buffers=(int)number("buffers",0,0,12);
    }
    private float number(String key,float d,float min,float max){
        try{
            float f=Float.parseFloat(p.getProperty(key,""+d));
            return Float.isFinite(f)?Math.min(max,Math.max(min,f)):d;
        }catch(NumberFormatException e){return d;}
    }
}
