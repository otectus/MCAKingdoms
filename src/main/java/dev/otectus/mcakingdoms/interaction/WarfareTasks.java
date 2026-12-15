package dev.otectus.mcakingdoms.interaction;

import dev.otectus.mcakingdoms.api.worldcontext.WorldContextApi;
import dev.otectus.mcakingdoms.compat.recruits.*;
import dev.otectus.mcakingdoms.warfare.*;
import dev.otectus.mcakingdoms.warfare.mobilization.*;
import dev.otectus.mcakingdoms.warfare.contracts.*;
import dev.otectus.mcakingdoms.worldcontext.WorldContextService;
import java.util.*;
import static dev.otectus.mcakingdoms.interaction.ActionRegistry.*;

public final class WarfareTasks {
    private static final Constraint ENCOUNTER_PAGE=Constraint.range(1,1563,"page",1);
    private static CampaignService campaigns(Context c){return CampaignService.get(c.server());}
    private static WorldContextApi.Provider world(Context c){return WorldContextApi.get(c.server()).orElseThrow(()->new IllegalArgumentException("World exploration is unavailable on this server."));}
    private static WorldContextService author(Context c){if(world(c) instanceof WorldContextService s)return s;throw new IllegalArgumentException("World authoring is unavailable.");}
    private static void task(String id,String title,boolean operator,boolean change,List<Field> fields,Handler handler){add(new Task("warfare."+id,"Warfare",title,change?"Native faction leadership and current political authorization are checked independently. Review the target and terms; military operations affect the selected settlement.":"Shows the warfare records you are allowed to see. Read-only.",operator,change,fields,c->campaigns(c).revision()+":"+WarfareRuntime.get(c.server()).revision()+":"+MobilizationSavedData.get(c.server()).revision(),handler));}
    private static void worldTask(String id,String title,boolean operator,boolean change,List<Field> fields,Handler handler){add(new Task("world."+id,"Exploration",title,change?"Only discovered places and authorized routes are shown. Travel and native objectives remain in the world.":"Only discovered places and authorized routes are shown. Read-only.",operator,change,fields,c->""+world(c).revision(),handler));}
    public static void init(){
        targets("native_faction",c->c.server().getScoreboard().getPlayerTeams().stream().filter(t->RecruitsMilitary.faction(c.server(),t.getName()).isPresent()).map(t->new Choice(t.getName(),t.getDisplayName().getString())).toList());
        targets("campaign",c->{var out=new ArrayList<Choice>();for(int offset=0;offset<=4096;offset+=64){var page=campaigns(c).campaigns(c.player,offset,64);for(var v:page)out.add(Choice.of(v.id().toString(),w("campaign","%s at %s",enumLabel(v.goal()),BasicTargets.settlement(c,v.settlement())),w("campaign.detail","%s · %s",enumLabel(v.phase()),Keyed.component(v.reason())),Map.of("revision",""+campaigns(c).revision())));if(page.size()<64)break;}return out;});
        targets("accord",c->{var out=new ArrayList<Choice>();for(int offset=0;offset<=4096;offset+=64){var page=campaigns(c).accords(c.player,offset,64);for(var v:page)out.add(Choice.of(v.id().toString(),w("accord","%s agreement at %s",enumLabel(v.sovereignty()),BasicTargets.settlement(c,v.settlement())),
                w("accord.detail","%s · %s · %s of 2 signatures\nParties: %s and %s\nNative relation: %s\nRecognized kingdom: %s\nExpiry: %s",enumLabel(v.phase()),Keyed.component(v.reason()),v.signatures().size(),factionName(c,v.first()),factionName(c,v.second()),
                        enumLabel(v.desired()),Names.kingdomName(c.server(),v.recognizedKingdom()),Names.remainingText(c.server(),v.expires())),Map.of("revision",""+campaigns(c).revision())));if(page.size()<64)break;}return out;});
        targets("deployment",c->{var out=new ArrayList<Choice>();for(int offset=0;offset<=8192;offset+=64){var page=MobilizationEvents.get(c.server()).deployments(c.player,offset,64);for(var v:page){var e=c.player.serverLevel().getEntity(v.unit());out.add(Choice.of(v.id().toString(),w("deployment","%s deployment · %s",enumLabel(v.doctrine()),e==null?w("deployment.unloaded","recruit (unloaded)"):e.getDisplayName()),w("deployment.detail","%s · %s",enumLabel(v.phase()),Keyed.component(v.detail())),Map.of("revision",""+MobilizationSavedData.get(c.server()).revision())));}if(page.size()<64)break;}return out;});
        targets("site",c->{var out=new ArrayList<Choice>();for(int offset=0;offset<=25000;offset+=32){var page=world(c).sites(c.player,offset,32);for(var v:page)out.add(new Choice(v.id().toString(),words(v.role())+" at "+v.position().toShortString(),v.dimension()+" · "+(v.contested()?"Contested":"Discovered")));if(page.size()<32)break;}return out;});
        targets("route",c->{var out=new ArrayList<Choice>();for(int offset=0;offset<=25000;offset+=32){var page=world(c).routes(c.player,offset,32);for(var v:page){String from=institutionName(c,v.fromInstitution()),to=institutionName(c,v.toInstitution());out.add(new Choice(v.id().toString(),from+" → "+to,"Checkpoint "+(v.nextCheckpoint()+1)+" of "+v.checkpoints().size()+" · "+v.status(),Map.of("revision",""+world(c).revision())));}if(page.size()<32)break;}return out;});
        targets("commodity",c->net.minecraftforge.registries.ForgeRegistries.ITEMS.getEntries().stream().filter(e->e.getValue()!=net.minecraft.world.item.Items.AIR).sorted(Map.Entry.comparingByKey(Comparator.comparing(Object::toString))).map(e->new Choice(e.getKey().location().toString(),words(e.getKey().location().getPath()),e.getKey().location().getNamespace())).toList());
        task("here","Inspect military control here",false,false,List.of(),c->WarfareRuntime.get(c.server()).here(c.player));
        task("inspect","Inspect settlement military control",false,false,List.of(pick("settlement","Settlement","settlement")),c->WarfareRuntime.get(c.server()).view(c.player,c.uuid("settlement")));
        task("map_here","Map the native faction here",false,true,List.of(pick("kingdom","Recognized kingdom","kingdom")),c->WarfareRuntime.get(c.server()).mapHere(c.player,c.id("kingdom")));
        task("bind_here","Bind the current native claim",false,true,List.of(pick("settlement","Settlement","settlement")),c->WarfareRuntime.get(c.server()).bindHere(c.player,c.uuid("settlement")));
        task("retire","Retire a native claim binding",true,true,List.of(pick("settlement","Settlement","settlement")),c->WarfareRuntime.get(c.server()).retire(c.player,c.uuid("settlement"),WarfareRuntime.get(c.server()).revision()));
        task("campaign_overview","Read local campaigns and control agreements",false,false,List.of(pick("settlement","Settlement","settlement")),c->campaigns(c).pageLines(c.player,c.uuid("settlement")));
        task("campaigns","Browse local campaigns",false,false,List.of(pick("campaign","Campaign","campaign")),c->List.of(c.choice("campaign").shown(),c.choice("campaign").shownDetail()));
        task("declare","Declare a military campaign",false,true,List.of(pick("goal","Campaign objective",c->enums(CampaignState.Goal.values())),pick("settlement","Target settlement","settlement"),text("reason","Reason and intended outcome")),c->{UUID request=UUID.randomUUID();return Outcomes.campaignAction(c,"declare",request,()->campaigns(c).declare(c.player,request,campaigns(c).revision(),c.uuid("settlement"),CampaignState.Goal.valueOf(c.text("goal").toUpperCase(Locale.ROOT)),c.text("reason")));});
        probe("warfare.declare",(c,operation)->Outcomes.campaign(c,"declare",UUID.fromString(operation)));
        task("retry_campaign","Resume a pending campaign declaration",false,true,List.of(pick("campaign","Campaign","campaign")),c->Outcomes.campaignAction(c,"retry",c.uuid("campaign"),()->campaigns(c).applyDeclaration(c.player,c.uuid("campaign"))));
        probe("warfare.retry_campaign",(c,operation)->Outcomes.campaign(c,"retry",UUID.fromString(operation)));
        task("withdraw","Withdraw from a campaign",false,true,List.of(pick("campaign","Campaign","campaign")),c->Outcomes.campaignAction(c,"withdraw",c.uuid("campaign"),()->campaigns(c).withdraw(c.player,c.uuid("campaign"))));
        probe("warfare.withdraw",(c,operation)->Outcomes.campaign(c,"withdraw",UUID.fromString(operation)));
        task("accord","Propose a settlement control agreement",false,true,List.of(pick("sovereignty","Proposed civic status",c->enums(CampaignState.Sovereignty.values())),pick("settlement","Settlement","settlement"),pick("counterpart","Other native faction","native_faction"),pick("kingdom","Recognized kingdom","kingdom"),text("terms","Agreement terms")),c->{UUID request=UUID.randomUUID();return Outcomes.accordAction(c,"propose",request,()->campaigns(c).propose(c.player,request,campaigns(c).revision(),c.uuid("settlement"),c.text("counterpart"),CampaignState.Relation.NEUTRAL,CampaignState.Sovereignty.valueOf(c.text("sovereignty").toUpperCase(Locale.ROOT)),c.text("kingdom"),c.text("terms")));});
        probe("warfare.accord",(c,operation)->Outcomes.accord(c,"propose",UUID.fromString(operation)));
        for(String action:List.of("sign","apply","reject")){task("accord_"+action,words(action)+" a control agreement",false,true,List.of(pick("accord","Control agreement","accord")),c->Outcomes.accordAction(c,action,c.uuid("accord"),()->switch(action){case "sign"->campaigns(c).sign(c.player,c.uuid("accord"),campaigns(c).revision());case "apply"->campaigns(c).applyAccord(c.player,c.uuid("accord"));default->campaigns(c).reject(c.player,c.uuid("accord"),campaigns(c).revision());}));
            probe("warfare.accord_"+action,(c,operation)->Outcomes.accord(c,action,UUID.fromString(operation)));}
        task("muster","Deploy a recruit temporarily",false,true,List.of(pick("unit","Recruit","native_recruit"),pick("doctrine","Deployment purpose",c->enums(MobilizationDoctrine.values()))),c->Outcomes.muster(c,()->MobilizationEvents.get(c.server()).muster(c.player,c.uuid("unit"),MobilizationDoctrine.valueOf(c.text("doctrine").toUpperCase(Locale.ROOT)))));
        probe("warfare.muster",(c,operation)->Outcomes.lease(c,"muster",operation));
        task("muster_nearby","Deploy nearby recruits temporarily",false,true,List.of(pick("doctrine","Deployment purpose",c->enums(MobilizationDoctrine.values()))),c->Outcomes.muster(c,()->MobilizationEvents.get(c.server()).musterNearby(c.player,MobilizationDoctrine.valueOf(c.text("doctrine").toUpperCase(Locale.ROOT)))));
        probe("warfare.muster_nearby",(c,operation)->Outcomes.lease(c,"muster",operation));
        for(String action:List.of("dismiss","recover")){task("deployment_"+action,action.equals("dismiss")?"End a temporary deployment":"Recover a recruit's original orders",false,true,List.of(pick("deployment","Deployment","deployment")),c->Outcomes.leaseAction(c,action,c.uuid("deployment"),()->action.equals("dismiss")?MobilizationEvents.get(c.server()).dismiss(c.player,c.uuid("deployment")):MobilizationEvents.get(c.server()).recover(c.player,c.uuid("deployment"))));
            probe("warfare.deployment_"+action,(c,operation)->Outcomes.lease(c,action,operation));}
        task("deployments","Inspect an active or retained deployment",false,false,List.of(pick("deployment","Deployment","deployment")),c->List.of(c.choice("deployment").shown(),c.choice("deployment").shownDetail()));
        task("contract","Choose civilian recovery work",false,true,List.of(pick("kind","Type of work",c->Arrays.stream(CivilianContractKind.values()).filter(k->!k.scoped()).map(k->new Choice(k.id(),words(k.id()))).toList()),pick("giver","Nearby civilian contact","nearby_npc")),c->{var result=CivilianContractService.offer(c.player,BasicTargets.contact(c,"giver"),CivilianContractKind.parse(c.text("kind")));if(!result.success())throw new IllegalArgumentException(PlayerWords.text(result.reason()));return PlayerWords.text(result.reason());});
        worldTask("sites","Browse discovered sites",false,false,List.of(pick("site","Site","site")),c->c.choice("site").label()+"\n"+c.choice("site").detail());
        worldTask("routes","Browse known routes",false,false,List.of(pick("route","Route","route")),c->c.choice("route").label()+"\n"+c.choice("route").detail());
        worldTask("encounters","Read your encounter contributions",false,false,List.of(number("page","Page",1,ENCOUNTER_PAGE)),c->{int page=c.integer("page",ENCOUNTER_PAGE);return world(c).encounters(c.player,(page-1)*16,16).stream().map(v->words(v.encounter().getPath())+" · contribution "+v.contribution()+" · repeat "+v.repeat()).toList();});
        worldTask("route_start","Begin a guided route",false,true,List.of(pick("route","Route","route")),c->worldResult(world(c).beginRoute(c.player,c.uuid("route"))));
        worldTask("resource","Request neutral resource access",false,true,List.of(pick("site","Resource site","site"),pick("commodity","Resource","commodity")),c->worldResult(world(c).requestNeutralResourceAccess(c.player,c.uuid("site"),c.id("commodity"))));
        worldTask("author_site","Create a world site here",true,true,List.of(text("role","Site role (for example camp or resource)")),c->author(c).authorSite(c.player,c.text("role")).map(id->"Site recorded. Players must discover it in person.").orElseThrow(()->new IllegalArgumentException("The site could not be saved.")));
        worldTask("author_route","Create an institution route",true,true,List.of(pick("fromInstitution","Starting institution","institution"),pick("toInstitution","Destination institution","institution")),c->author(c).authorRoute(c.player,c.uuid("fromInstitution"),c.uuid("toInstitution")).map(id->"Route created between the selected institutions.").orElseThrow(()->new IllegalArgumentException("Operational institutions and nearby discovered sites are required.")));
        worldTask("author_resource","Configure neutral resource access",true,true,List.of(pick("site","Resource site","site"),pick("returnSite","Independent return site","site"),pick("commodity","Resource","commodity"),pick("excluded","Excluded commodity","commodity")),c->{if(!author(c).authorNeutralResource(c.player,c.uuid("site"),c.uuid("returnSite"),Set.of(c.id("commodity")),Set.of(c.id("excluded"))))throw new IllegalArgumentException("Both sites must be discovered and the resource site must be outside a settlement.");return "Neutral access policy saved.";});

        nativeTask("enlist","Volunteer or enlist in native service",true,List.of(pick("settlement","Settlement","settlement")),c->{
            var res=dev.otectus.mcakingdoms.warfare.service.CareerService.enlist(c.player,UUID.randomUUID(),c.uuid("settlement"),Set.of("service_pack"));
            if(!res.ok())throw new InteractionNetwork.FormException(w(res.reasonKey(),res.fallbackMessage()));
            return w("native.enlisted","Enlisted in garrison service as %s.",nativeRank(res.value().rank()));});
        nativeTask("career","Inspect your military service record",false,List.of(),c->{
            var state=dev.otectus.mcakingdoms.warfare.service.WarfareStateData.get(c.server()).current();
            var career=state.careers.get(c.player.getUUID());
            if(career==null)return List.of(w("native.career.none","No military service record recorded yet. Enlist at a recognized settlement first."));
            return List.of(
                    w("native.career.summary","Rank: %s · Merit: %s · Status: %s",
                            nativeRank(career.rank()),career.meritPoints(),
                            career.activeDuty()?w("native.active_duty.yes","Active duty"):w("native.active_duty.no","Inactive")),
                    w("native.career.deeds","Deliveries: %s · Rescues: %s · Defenses: %s",
                            career.verifiedDeliveries(),career.verifiedRescues(),career.verifiedDefenses()),
                    w("native.career.gear","Borrowed gear owed: %s · Pension: %s",
                            career.borrowedEquipmentOutstanding(),career.pensionAccrued()));});
        nativeTask("return_equipment","Return borrowed service equipment",true,List.of(),c->{
            var res=dev.otectus.mcakingdoms.warfare.service.CareerService.returnBorrowedEquipment(c.player);
            if(!res.ok())throw new InteractionNetwork.FormException(w(res.reasonKey(),res.fallbackMessage()));
            return w("native.returned_equipment","Borrowed service equipment reconciled cleanly.");});
        nativeTask("discharge","Request honorable discharge",true,List.of(),c->{
            var res=dev.otectus.mcakingdoms.warfare.service.CareerService.discharge(c.player,false);
            if(!res.ok())throw new InteractionNetwork.FormException(w(res.reasonKey(),res.fallbackMessage()));
            return w("native.discharged","Honorable discharge recorded. Pension balance: %s.",res.value().pensionAccrued());});
        nativeTask("service_contract","Accept a military or relief contract",true,List.of(
                pick("settlement","Settlement","settlement"),
                pick("service_kind","Contract role",c2->Arrays.stream(dev.otectus.mcakingdoms.warfare.domain.ServiceEngine.ServiceKind.values())
                        .map(k->Choice.of(k.name(),w("service_kind."+k.id,words(k.id)))).toList())),c->{
            var kind=dev.otectus.mcakingdoms.warfare.domain.ServiceEngine.ServiceKind.valueOf(c.text("service_kind"));
            var res=dev.otectus.mcakingdoms.warfare.service.CareerService.acceptContract(c.player,UUID.randomUUID(),kind,c.uuid("settlement"),false);
            if(!res.ok())throw new InteractionNetwork.FormException(w(res.reasonKey(),res.fallbackMessage()));
            return w("native.contract_accepted","Accepted %s service contract.",w("service_kind."+kind.id,words(kind.id)));});
        nativeTask("drill","Run a repeatable training drill",true,List.of(
                pick("drill","Training drill",c2->Arrays.stream(dev.otectus.mcakingdoms.warfare.domain.ServiceEngine.DrillKind.values())
                        .map(k->Choice.of(k.name(),w("drill_kind."+k.id,words(k.id)))).toList())),c->{
            var state=dev.otectus.mcakingdoms.warfare.service.WarfareStateData.get(c.server()).current();
            UUID companyId=state.companies.values().stream()
                    .filter(co->c.player.hasPermissions(2)||c.player.getUUID().equals(co.commanderId()))
                    .map(dev.otectus.mcakingdoms.warfare.domain.ForceModel.Company::id).findFirst().orElse(null);
            if(companyId==null)throw new InteractionNetwork.FormException(w("native.no_company","Command or form a company before drilling."));
            var drill=dev.otectus.mcakingdoms.warfare.domain.ServiceEngine.DrillKind.valueOf(c.text("drill"));
            var res=dev.otectus.mcakingdoms.warfare.service.CareerService.runTrainingDrill(c.player,companyId,drill);
            if(!res.ok())throw new InteractionNetwork.FormException(w(res.reasonKey(),res.fallbackMessage()));
            return w("native.drill_done","Completed non-lethal %s drill across %s soldiers.",w("drill_kind."+drill.id,words(drill.id)),res.value());});
    }
    private static net.minecraft.network.chat.Component nativeRank(dev.otectus.mcakingdoms.warfare.domain.CareerModel.MilitaryRank rank){
        return w("rank."+rank.name().toLowerCase(Locale.ROOT),words(rank.name()));
    }
    private static void nativeTask(String id,String title,boolean change,List<Field> fields,Handler handler){
        add(new Task("warfare."+id,"Warfare",title,change?"Native military service action verified on the server without requiring optional mods.":"Inspect your native warfare career or standing record. Read-only.",false,change,fields,c->""+dev.otectus.mcakingdoms.warfare.service.WarfareStateData.get(c.server()).current().revision,handler));
    }
    private static net.minecraft.network.chat.Component w(String key,String fallback,Object... args){return tr("interaction.mcakingdoms.warfare."+key,fallback,args);}
    private static String factionName(Context c,String id){var team=c.server().getScoreboard().getPlayerTeam(id);return team==null?id:team.getDisplayName().getString();}
    private static String worldResult(WorldContextApi.Action result){if(!result.allowed())throw new IllegalArgumentException(words(result.reason()));return words(result.reason());}
    private static String institutionName(Context c,UUID id){return c.choices("institution").stream().filter(v->v.value().equals(id.toString())).map(Choice::label).findFirst().orElse("Known institution");}
    private WarfareTasks(){}
}
