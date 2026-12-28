package dev.otectus.mcakingdoms.civic;

import com.google.gson.Gson;
import dev.otectus.mcakingdoms.persistence.AtomicSavedDataWriter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import java.util.*;

/** Sparse appointments and introduction receipts. Provider building/government state is never copied. */
final class CivicSavedData extends dev.otectus.mcakingdoms.persistence.DurableSavedData {
    static final String NAME="mcakingdoms_civic_network";
    private static final Gson JSON=new Gson();
    record Site(UUID settlement,String dimension,int villageId,int buildingId,String family,String type,int x,int y,int z) { }
    record Chapter(UUID id,String organization,UUID institution,Site site,UUID appointedBy,long revision) {
        Chapter(UUID id,String organization,UUID institution,UUID appointedBy,long revision) { this(id,organization,institution,null,appointedBy,revision); }
    }
    record Seed(UUID npc,String organization,UUID settlement,String dimension,Integer village,UUID receipt,long revision) { }
    record Contact(UUID npc,UUID chapter,UUID appointedBy,long revision) { }
    record Introduction(UUID player,String organization,UUID source,UUID target,UUID settlement,long createdAt) { }
    static final class State {
        long revision;
        Map<UUID,Chapter> chapters=new LinkedHashMap<>();
        Map<UUID,Contact> contacts=new LinkedHashMap<>();
        Map<UUID,Seed> seeds=new LinkedHashMap<>();
        Set<UUID> dismissed=new LinkedHashSet<>();
        Map<String,Introduction> introductions=new LinkedHashMap<>();
        /** Moves chapter sites, pending appointments and introduction receipts of a merged settlement to the survivor. */
        boolean redirectSettlement(UUID retired,UUID survivor) {
            boolean changed=false;
            for(var entry:chapters.entrySet()){var c=entry.getValue();var b=c.site();
                if(b==null||!retired.equals(b.settlement()))continue;
                entry.setValue(new Chapter(c.id(),c.organization(),c.institution(),new Site(survivor,b.dimension(),b.villageId(),b.buildingId(),b.family(),b.type(),b.x(),b.y(),b.z()),c.appointedBy(),c.revision()));changed=true;}
            for(var entry:seeds.entrySet()){var s=entry.getValue();
                if(!retired.equals(s.settlement()))continue;
                entry.setValue(new Seed(s.npc(),s.organization(),survivor,s.dimension(),s.village(),s.receipt(),s.revision()));changed=true;}
            for(var entry:introductions.entrySet()){var i=entry.getValue();
                if(!retired.equals(i.settlement()))continue;
                entry.setValue(new Introduction(i.player(),i.organization(),i.source(),i.target(),survivor,i.createdAt()));changed=true;}
            return changed;
        }
        void validate() {
            if(revision<0||chapters==null||contacts==null||seeds==null||dismissed==null||dismissed.contains(null)||dismissed.size()>16384||introductions==null||chapters.size()>4096||contacts.size()>16384||seeds.size()>16384||introductions.size()>100000)
                throw new IllegalArgumentException("Civic state capacity or schema invalid");
            chapters.forEach((id,c)->{ if(c==null||!id.equals(c.id)||(c.institution==null)==(c.site==null)||c.appointedBy==null||c.revision<0||c.revision>revision||
                    c.organization==null||c.organization.length()>128||net.minecraft.resources.ResourceLocation.tryParse(c.organization)==null) throw new IllegalArgumentException("Invalid chapter"); });
            chapters.values().stream().filter(c->c.site!=null).forEach(c->{var b=c.site;
                if(b.settlement==null||b.dimension==null||net.minecraft.resources.ResourceLocation.tryParse(b.dimension)==null||b.villageId<0||b.buildingId<0||b.family==null||b.family.length()>64||b.type==null||b.type.length()>64)throw new IllegalArgumentException("Invalid civic site"); });
            seeds.forEach((id,seed)->{
                if(seed!=null&&((seed.dimension==null)!=(seed.village==null)||seed.village!=null&&seed.village<0||seed.dimension!=null&&(seed.dimension.length()>128||net.minecraft.resources.ResourceLocation.tryParse(seed.dimension)==null)))throw new IllegalArgumentException("Invalid pending community reference");
                if(seed==null||!id.equals(seed.npc)||seed.receipt==null||(seed.settlement==null&&(seed.dimension==null||seed.village==null||seed.village<0))||seed.organization==null||net.minecraft.resources.ResourceLocation.tryParse(seed.organization)==null||seed.revision<0||seed.revision>revision)throw new IllegalArgumentException("Invalid authored role");});
            contacts.forEach((id,c)->{ if(c==null||!id.equals(c.npc)||c.appointedBy==null||!chapters.containsKey(c.chapter)||c.revision<0||c.revision>revision) throw new IllegalArgumentException("Invalid contact"); });
            introductions.forEach((key,i)->{ if(i==null||i.player==null||i.source==null||i.target==null||i.settlement==null||i.organization==null||i.createdAt<0||
                    !key.equals(i.player+"|"+i.organization)) throw new IllegalArgumentException("Invalid introduction"); });
        }
    }
    private State state=new State();
    private CompoundTag preserved;
    private String diagnostic="";
    static CivicSavedData get(MinecraftServer server) {
        if(!server.isSameThread()) throw new IllegalStateException("Civic network requires server thread");
        return server.overworld().getDataStorage().computeIfAbsent(new net.minecraft.world.level.saveddata.SavedData.Factory<>(CivicSavedData::new, (tag, registries) -> CivicSavedData.load(tag)), NAME);
    }
    static CivicSavedData load(CompoundTag tag) {
        var data=new CivicSavedData();
        try {
            if(!tag.contains("Schema",Tag.TAG_INT)||tag.getInt("Schema")!=1||!dev.otectus.mcakingdoms.persistence.NbtJsonPayload.has(tag,"Payload")) throw new IllegalArgumentException("Unsupported civic schema");
            data.state=JSON.fromJson(dev.otectus.mcakingdoms.persistence.NbtJsonPayload.read(tag,"Payload",32_000_000),State.class); Objects.requireNonNull(data.state).validate();
        } catch(RuntimeException failure) { data.state=new State();data.preserved=tag.copy();data.diagnostic="Civic network is read-only: "+failure.getMessage(); }
        return data;
    }
    State state() { return state; }
    boolean writable() { return preserved==null; }
    public static dev.otectus.mcakingdoms.persistence.StoreStatus status(net.minecraft.server.MinecraftServer server) { var data=get(server); return dev.otectus.mcakingdoms.persistence.StoreStatus.of(NAME,data.writable(),data.diagnostic()); }
    String diagnostic() { return diagnostic; }
    State copy() { if(!writable()) throw new IllegalStateException(diagnostic); return JSON.fromJson(JSON.toJson(state),State.class); }
    boolean commit(MinecraftServer server,State candidate) {
        if(!writable()) return false; candidate.validate();
        try {
            CompoundTag tag=new CompoundTag();tag.putInt("Schema",1);dev.otectus.mcakingdoms.persistence.NbtJsonPayload.put(tag,"Payload",JSON.toJson(candidate));
            AtomicSavedDataWriter.write(server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME+".dat").toFile(),tag);
            state=candidate;setDirty(false);return true;
        } catch(java.io.IOException failure) { com.mojang.logging.LogUtils.getLogger().error("Civic transaction was not saved",failure);return false; }
    }
    @Override public boolean isDirty() { return writable()&&super.isDirty(); }
    @Override public CompoundTag save(CompoundTag tag) {
        if(!writable()) return preserved.copy();tag.putInt("Schema",1);dev.otectus.mcakingdoms.persistence.NbtJsonPayload.put(tag,"Payload",JSON.toJson(state));return tag;
    }
}
