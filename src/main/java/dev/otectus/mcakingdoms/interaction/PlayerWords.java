package dev.otectus.mcakingdoms.interaction;

import com.google.gson.JsonParser;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Common-side English fallback for labels returned by servers, without loading client language classes.
 * Result text is never rewritten by pattern matching: services are expected to name records, not identifiers.
 */
public final class PlayerWords {
    private static final Map<String,String> WORDS=new HashMap<>();
    private static final int LIMIT=16000;
    private static final Pattern FORMAT_PATTERN=Pattern.compile("%(?:(\\d+)\\$)?([A-Za-z%])");
    private static final Pattern KEY_SHAPE=Pattern.compile("[a-z][a-z0-9_]*(?:\\.[a-z0-9_/-]+){2,}");
    private static final Set<String> KNOWN_KEY_ROOTS=Set.of(
            "realm","politics","interaction","task","warfare","civic","organization","progression","condition",
            "evolution","dynasty","development","heraldry","facts","reload","waystones","external","unavailable",
            "subtitles","screen","gui","menu","command","notice","message","text","kingdom","mcakingdoms",
            "mcaconversations","steward","document","guide","worldcontext","assignment","book","faction",
            "item","block","entity","biome","effect","enchantment","tooltip","chat","key");
    static {try(var stream=PlayerWords.class.getResourceAsStream("/assets/mcakingdoms/lang/en_us.json")){if(stream!=null)JsonParser.parseReader(new InputStreamReader(stream,StandardCharsets.UTF_8)).getAsJsonObject().entrySet().forEach(e->WORDS.put(e.getKey(),e.getValue().getAsString()));}catch(Exception ignored){}}
    public static String text(String value){if(encoded(value))return resolveComponent(Keyed.component(value));return WORDS.getOrDefault(value,value);}
    /** True for a service result encoded by {@link Keyed#text}: a component's JSON. */
    static boolean encoded(String value){return value!=null&&value.startsWith("{\"")&&value.endsWith("}");}
    /** True when the value is a bundled translation key rather than free text. */
    public static boolean isKey(String value){return value!=null&&WORDS.containsKey(value);}
    /** True when {@code value} looks like an unresolved dotted translation key rather than prose. */
    public static boolean looksLikeTranslationKey(String value){
        if(value==null||value.isBlank())return false;
        String trimmed=value.trim();
        if(!KEY_SHAPE.matcher(trimmed).matches())return false;
        int dot=trimmed.indexOf('.');
        return dot>0&&KNOWN_KEY_ROOTS.contains(trimmed.substring(0,dot));
    }
    /**
     * Resolves a bundled key, JSON-encoded {@link Keyed} text, or plain string into readable text,
     * preferring the active {@link Language} when available and falling back to bundled English on dedicated servers.
     */
    public static String resolveText(String value){
        if(value==null||value.isEmpty())return "";
        if(encoded(value))return resolveComponent(Keyed.component(value));
        if(isKey(value))return resolveComponent(literalOrKey(value));
        return value;
    }
    /**
     * Resolves any {@link Component} tree into readable text even on a dedicated server whose {@link Language}
     * lacks mod lang files, substituting bundled English entries and {@code %s}/{@code %N$s} arguments cleanly.
     */
    public static String resolveComponent(Component component){
        if(component==null)return "";
        StringBuilder out=new StringBuilder();
        appendResolved(component,out);
        return out.toString();
    }
    /** Humanizes the trailing token of an unresolved dotted translation key as a safe last-resort label. */
    public static String humanizeKey(String key){
        if(key==null||key.isBlank())return "";
        String s=key.trim();
        int dot=s.lastIndexOf('.');
        String tail=dot>=0&&dot+1<s.length()?s.substring(dot+1):s;
        int colon=tail.lastIndexOf(':');
        if(colon>=0&&colon+1<tail.length())tail=tail.substring(colon+1);
        return ActionRegistry.words(tail.replace('/',' '));
    }
    private static void appendResolved(Component component,StringBuilder out){
        var contents=component.getContents();
        if(contents instanceof PlainTextContents literal){
            out.append(literal.text());
        }else if(contents instanceof TranslatableContents tc){
            String key=tc.getKey();
            String template=null;
            try{
                Language lang=Language.getInstance();
                if(lang!=null&&lang.has(key))template=lang.getOrDefault(key);
            }catch(Throwable ignored){}
            if(template==null&&WORDS.containsKey(key))template=WORDS.get(key);
            if(template==null){
                String fb=tc.getFallback();
                if(fb!=null&&!fb.isEmpty()&&!fb.equals(key))template=fb;
            }
            if(template==null){
                template=looksLikeTranslationKey(key)?humanizeKey(key):key;
            }
            out.append(formatTemplate(template,tc.getArgs()));
        }else{
            out.append(component.getString());
            return;
        }
        for(Component sibling:component.getSiblings()){
            appendResolved(sibling,out);
        }
    }
    private static String formatTemplate(String template,Object[] rawArgs){
        if(template==null||template.isEmpty())return "";
        if(template.indexOf('%')<0)return template;
        Object[] args=rawArgs==null?new Object[0]:rawArgs;
        Matcher m=FORMAT_PATTERN.matcher(template);
        StringBuilder sb=new StringBuilder(template.length()+16);
        int last=0;
        int nextIdx=0;
        while(m.find()){
            String conv=m.group(2);
            if("%".equals(conv)){
                sb.append(template,last,m.start()).append('%');
                last=m.end();
                continue;
            }
            if(!"s".equals(conv))continue;
            int idx=m.group(1)!=null?Integer.parseInt(m.group(1))-1:nextIdx++;
            if(idx>=0&&idx<args.length){
                sb.append(template,last,m.start()).append(resolveArg(args[idx]));
                last=m.end();
            }
        }
        sb.append(template,last,template.length());
        return sb.toString();
    }
    private static String resolveArg(Object arg){
        if(arg==null)return "";
        if(arg instanceof Component c)return resolveComponent(c);
        return String.valueOf(arg);
    }
    /** Plain text for a handler result: joined paragraphs, keys resolved, selected record values shown by their labels, bounded. */
    public static String safe(Object value,ActionRegistry.Context context){
        String result=value instanceof Collection<?> list?String.join("\n\n",list.stream().map(PlayerWords::plain).toList()):plain(value);
        result=text(result);
        result=labels(result,context);
        return result.length()>LIMIT?result.substring(0,LIMIT)+"\nMore details are available by selecting a narrower task.":result;
    }
    /**
     * Component form of a handler result. A {@link Component} paragraph is kept as built (translation key, arguments and
     * player-authored literals intact); a string paragraph that is a bundled key becomes translatable; any other string
     * stays literal. Nothing is converted to English and back.
     */
    public static Component component(Object value,ActionRegistry.Context context){
        List<?> paragraphs=value instanceof Collection<?> list?List.copyOf(list):List.of(value==null?"":value);
        MutableComponent out=Component.empty();int length=0;boolean first=true;
        for(Object item:paragraphs){
            if(!first)out.append("\n\n");first=false;
            if(item instanceof Component built){
                int size=built.getString().length();
                if(length+size>LIMIT){out.append(ActionRegistry.tr("interaction.mcakingdoms.truncated","More details are available by selecting a narrower task."));break;}
                length+=size;out.append(built);continue;
            }
            String paragraph=String.valueOf(item);
            if(encoded(paragraph)){Component built=Keyed.component(paragraph);int size=built.getString().length();
                if(length+size>LIMIT){out.append(ActionRegistry.tr("interaction.mcakingdoms.truncated","More details are available by selecting a narrower task."));break;}
                length+=size;out.append(built);continue;}
            if(length+paragraph.length()>LIMIT){out.append(ActionRegistry.tr("interaction.mcakingdoms.truncated","More details are available by selecting a narrower task."));break;}
            length+=paragraph.length();
            out.append(isKey(paragraph)?ActionRegistry.tr(paragraph,WORDS.get(paragraph)):Component.literal(labels(paragraph,context)));
        }
        return out;
    }
    /**
     * One service message for a player: a bundled translation key becomes translatable (English as fallback), anything
     * else stays literal. For messages outside a task form, such as command feedback and the Kingdom screen (F14).
     */
    public static Component component(String value){return Keyed.component(value);}
    /** A bundled key as translatable text, anything else literal; {@link Keyed#component(String)} reads encoded results first. */
    static Component literalOrKey(String value){
        if(value==null)return Component.empty();
        return isKey(value)?ActionRegistry.tr(value,WORDS.get(value)):Component.literal(value);
    }
    /** English reading of one paragraph, for logs, tests and string-only consumers. */
    private static String plain(Object value){return value instanceof Component built?built.getString():String.valueOf(value);}
    private static String labels(String result,ActionRegistry.Context context){
        for(var entry:context.values().entrySet()){var choice=context.choice(entry.getKey());if(choice!=null&&!choice.value().isBlank())result=result.replace(choice.value(),choice.label());}
        return result;
    }
    private PlayerWords(){}
}
