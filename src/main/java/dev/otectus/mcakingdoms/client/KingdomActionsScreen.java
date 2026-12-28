package dev.otectus.mcakingdoms.client;

import com.google.gson.JsonParser;
import dev.otectus.mcakingdoms.client.rich.Pieces;
import dev.otectus.mcakingdoms.client.book.BookButton;
import dev.otectus.mcakingdoms.client.book.BookLayout;
import dev.otectus.mcakingdoms.client.book.BookPieces;
import dev.otectus.mcakingdoms.client.book.BookSearchBox;
import dev.otectus.mcakingdoms.client.book.BookSkin;
import dev.otectus.mcakingdoms.client.book.BookIllustrations;
import dev.otectus.mcakingdoms.client.rich.RichPanel;
import dev.otectus.mcakingdoms.interaction.InteractionNetwork;
import dev.otectus.mcakingdoms.interaction.PlayerWords;
import dev.otectus.mcakingdoms.interaction.SearchText;
import dev.otectus.mcakingdoms.presentation.PresentationConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import org.lwjgl.glfw.GLFW;
import java.util.*;

/**
 * Named task browser and server-reviewed forms, with no chat or command execution path.
 *
 * <p>The key opens a start view: where you are, up to three next steps the server derives from your own state, your
 * favourite and recent tasks, and the Guide, Guilds and Settings. The catalogue arrives as an index of the tasks the
 * server authorizes for this player and is searched here, in the player's own language (resource packs included) as well
 * as English, including goal phrases ("paid work") and categories. A task this server cannot run stays listed with its
 * reason. Opening a task, every choice list and every action stays server-side and is validated there.
 */
public final class KingdomActionsScreen extends Screen {
    static final int ROW=24;
    /** One authorized task from the index: {@code group} is its stable category; {@code unavailable} names why it cannot run here. */
    private record IndexEntry(String id,boolean consequential,String title,String category,String help,String group,int context,String visibility,String unavailable,String reason,String learn) {}
    private static final List<String> GROUPS=List.of("PLACES","GUILDS","GOVERNMENT","EXPLORATION","CONFLICT","WORLD_EVENTS","HELP","OPERATOR");
    private final Screen parent;
    private final String initialTask,initialSearch,prefill;
    private InteractionNetwork.Reply reply;
    /** The last start view from the server, shown again by Start without asking. */
    private InteractionNetwork.Reply start;
    private UUID pending,lateRequest,actionRequest;
    private InteractionNetwork.Request lastSent;
    private int timeout,localPage,categoryPage,debounce;
    private EditBox input;
    /** What the player typed in a choice search since the last request, kept over a reply for an older query. */
    private String typedSearch;
    private MenuTextPanel detail, taskPreview;
    private static final String SETTLEMENT_REPORT_KEY = "realm.mcakingdoms.view.settlement.local";
    private final Map<Button, TaskPreview> previews = new LinkedHashMap<>();
    private record TaskPreview(Component label, Component body) { }
    private TaskPreview visiblePreview;
    private RichPanel startPanel, shortcutPanel;
    private BookLayout folio;
    private int pageHeight;
    private Component notice=null;
    private int left,w,rows;
    private final List<Button> rowButtons=new ArrayList<>();
    private final Map<Button,String> rowIds=new HashMap<>();
    private final Map<String,Button> controls=new LinkedHashMap<>();
    /** The authorized catalogue from the server, searched locally; null until it arrives. */
    private List<IndexEntry> index;
    private boolean operatorIndex,showHelp,choosingEdit,showingCategories,showingJournal,showUnavailable,wantStart;
    private String catalogueSearch="",group="";
    private Set<String> relatedPrefixes=Set.of();
    /** What had keyboard focus before a request, restored by stable identity after the reply. */
    private String focusedRow,focusedControl;
    private int caret=-1,highlight=-1;
    private String narrated="";
    private record TaskOrigin(InteractionNetwork.Reply reply, String query, String group, Set<String> related,
                              int page, String row, String control, int caret, int highlight) { }
    private TaskOrigin taskOrigin;
    private RichPanel.Anchor hubAnchor, journalAnchor, shortcutsAnchor;
    private String hubTarget;
    private boolean readingShortcuts;
    public KingdomActionsScreen(Screen parent,String initialTask,String initialSearch){this(parent,initialTask,initialSearch,"");}
    /** {@code prefill} is a JSON object of task field keys to values known by the opening screen, such as the settlement it shows. */
    public KingdomActionsScreen(Screen parent,String initialTask,String initialSearch,String prefill){
        super(text("hub.title","Kingdom Hub"));this.parent=parent;this.initialTask=initialTask;this.initialSearch=initialSearch==null?"":initialSearch;this.prefill=prefill;this.catalogueSearch=this.initialSearch;
        wantStart=initialTask.isEmpty()&&this.initialSearch.isEmpty()&&PresentationConfig.TASKS_START.get()==PresentationConfig.TasksStart.START;
    }
    static MutableComponent text(String key,String fallback,Object... args){return Component.translatableWithFallback("interaction.mcakingdoms."+key,fallback,args);}
    @Override public void resize(Minecraft client,int width,int height){
        String draft=input==null?null:input.getValue();
        var anchor=startPanel==null?null:startPanel.anchor();
        var shortcuts=shortcutPanel==null?null:shortcutPanel.anchor();
        boolean readingShortcuts=shortcutPanel!=null&&getFocused()==shortcutPanel;
        super.resize(client,width,height);
        if(draft!=null&&input!=null)input.setValue(draft);
        if(anchor!=null&&startPanel!=null)startPanel.setPieces(startPanel.pieces(),shortcutPanel==null&&readingShortcuts?shortcuts:anchor);
        if(shortcuts!=null&&shortcutPanel!=null)shortcutPanel.setPieces(shortcutPanel.pieces(),shortcuts);
    }
    private <T extends AbstractWidget> T addPageWidget(T widget){
        widget.setY(widget.getY()+folio.y());
        return addRenderableWidget(widget);
    }
    private <T extends AbstractWidget> T control(String role,T widget){controls.put(role,widget instanceof Button button?button:null);addPageWidget(widget);return widget;}
    private boolean listing(){return reply!=null&&!showHelp&&!showingCategories&&(reply.mode().equals("tasks")||reply.mode().equals("choice"));}
    private boolean compactLayout(){return pageHeight<210;}
    private int listRowTop(){return compactLayout()?74:87;}
    @Override protected void init(){
        input=null;rowButtons.clear();rowIds.clear();controls.clear();startPanel=null;shortcutPanel=null;taskPreview=null;visiblePreview=null;previews.clear();
        folio=BookLayout.fit(width,height);pageHeight=folio.height()-8;boolean compact=compactLayout();int rowTop=listRowTop();
        w=folio.width()-28;left=folio.x()+14;rows=Math.max(1,(pageHeight-(rowTop+66))/ROW);int third=(w-32)/3;
        if(reply==null){detail=addPageWidget(new MenuTextPanel(left+8,42,w-16,pageHeight-84,text("connecting","Connecting")).manuscript());detail.setContent(List.of(notice==null?text("requesting","Requesting your available tasks…"):notice));
            control("close",BookButton.builder(text("close","Close"),b->onClose()).bounds(left+8,pageHeight-32,80,20).build());
            if(pending==null){if(!initialTask.isEmpty())send("TASK",initialTask,"",0);else if(wantStart)send("START","","",0);else send("INDEX","","",0);}return;}
        if(showHelp){initHelp(third);return;}
        if(showingCategories){initCategories(third);restoreFocus(false);return;}
        if(showingJournal){initJournal(third);restoreFocus(false);return;}
        if(reply.mode().equals("start")){initStart(third);restoreFocus(false);return;}
        boolean tasks=reply.mode().equals("tasks"),listing=listing();
        int searchY=compactLayout()?32:37;
        if(listing){
            localPage=Math.min(localPage,Math.max(0,(reply.options().size()-1)/rows));
            Component searchHint = tasks ? text("search.short","Search tasks") : text("search","Search");
            input=addPageWidget(new BookSearchBox(font,left+8,searchY,w-162,20,searchHint));input.setMaxLength(100);
            input.setValue(!tasks&&typedSearch!=null?typedSearch:reply.value());input.setHint(searchHint);
            if(caret>=0&&input.getValue().length()>=caret){input.setCursorPosition(caret);input.setHighlightPos(Math.min(Math.max(0,highlight),input.getValue().length()));}
            input.setResponder(value->{var clear=controls.get("clear");if(clear!=null)clear.active=!value.isEmpty()&&pending==null;
                // The catalogue is searched here as you type; record choices are searched on the server after a pause.
                if(reply!=null&&reply.mode().equals("tasks")){if(!value.equals(catalogueSearch)){catalogueSearch=value;caret=input.getCursorPosition();highlight=caret;focusedControl="search_box";localPage=0;showCatalogue();}}
                else{typedSearch=value;debounce=8;}});
            var clear=control("clear",BookButton.builder(text("search.clear","Clear"),b->clearSearch()).bounds(left+w-150,searchY,60,20).tooltip(Tooltip.create(text("search.clear.help","Clear the search and show every entry again."))).build());clear.active=!input.getValue().isEmpty();
            control("search",BookButton.builder(text("search","Search"),b->search()).bounds(left+w-86,searchY,78,20).build());
            int start=localPage*rows;
            boolean preview = tasks && w >= 440 && !reply.options().isEmpty();
            int rowWidth = preview ? (w - 26) * 3 / 5 : w - 16;
            for(int i=0;i<rows&&start+i<reply.options().size();i++){
                var option=reply.options().get(start+i);
                Component label=option.labelComponent(),detailText=option.detailComponent();
                Component first=tasks?label:option.selected()?Component.literal("✓ ").append(label):label;
                Component second=tasks&&option.selected()?text("changes","Changes records").append(" · ").append(detailText):detailText;
                var rowBuilder = BookButton.builder(first, b -> {
                    if(tasks){focusedRow=option.key();open(option.key());}else send("PICK",option.key(),"",0);
                }).bounds(left+8,rowTop+i*ROW,rowWidth,20)
                        .createNarration(supplier->supplier.get().append(". ").append(second));
                if (!preview) rowBuilder.tooltip(Tooltip.create(label.copy().append("\n").append(second)));
                var row = rowBuilder.build().kind(BookButton.Kind.INDEX).selected(!tasks&&option.selected());
                if (!tasks && second.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents price
                        && price.getKey().equals("interaction.mcakingdoms.realm.market.price")) row.offer(label, second);
                rowButtons.add(addPageWidget(row));rowIds.put(row,option.id()==null?option.key():option.id());
                if (preview) previews.put(row, new TaskPreview(label, second));
            }
            if (preview) {
                taskPreview = addPageWidget(new MenuTextPanel(left + 18 + rowWidth, rowTop, w - 26 - rowWidth,
                        pageHeight - 67 - rowTop, text("task_details", "Task details")).manuscript());
            }
            if(reply.options().isEmpty()){detail=addPageWidget(new MenuTextPanel(left+8,rowTop,w-16,Math.max(36,pageHeight-(rowTop+73)),emptyHeading()).manuscript());detail.setContent(paragraphs(reply.detailComponent()));}
            int y=pageHeight-61;
            if ((reply.options().size() > rows) || !tasks && (reply.page() > 0 || reply.more())) {
            var previous=control("previous",BookButton.builder(text("previous","Previous page"),b->{if(localPage>0){localPage--;rebuildWidgets();}else send("FILTER","",input.getValue(),reply.page()-1);}).bounds(left+8,y,Math.min(125,third),20).build());previous.active=localPage>0||!tasks&&reply.page()>0;
            var next=control("next",BookButton.builder(text("next","Next page"),b->{if((localPage+1)*rows<reply.options().size()){localPage++;rebuildWidgets();}else{localPage=0;send("FILTER","",input.getValue(),reply.page()+1);}}).bounds(left+w-Math.min(125,third)-8,y,Math.min(125,third),20).build());next.active=(localPage+1)*rows<reply.options().size()||!tasks&&reply.more();
            }
            if(reply.multi())control("use",BookButton.builder(text("use_selections","Use selections"),b->send("NEXT","","",0)).bounds(left+w/3,y,w/3,20).build());
            else if(tasks)control("categories",BookButton.builder(group.isEmpty()?text("categories","Categories…"):text("category.current","Category: %s",groupLabel(group)),b->{showingCategories=true;localPage=0;rebuildWidgets();}).bounds(left+w/3,y,w/3,20)
                    .tooltip(Tooltip.create(text("categories.help","Show only one kind of task: places, guilds and jobs, government, exploration, conflict or world events."))).build());
        }else if(reply.mode().equals("text")){
            detail=addPageWidget(new MenuTextPanel(left+8,40,w-16,pageHeight-145,reply.titleComponent()).manuscript().beneathTitle());detail.setContent(paragraphs(reply.detailComponent()));
            input=addPageWidget(new BookSearchBox(font,left+8,pageHeight-96,w-16,20,reply.titleComponent()));input.setMaxLength(512);input.setValue(reply.value());
            control("continue",BookButton.builder(text("continue","Continue"),b->send("NEXT",input.getValue(),"",0)).bounds(left+w-108,pageHeight-61,100,20).build());setInitialFocus(input);
        }else if(reply.mode().equals("review")&&choosingEdit){
            // Choose which answer to change; the server returns that field with the earlier answer kept as the draft.
            localPage=Math.min(localPage,Math.max(0,(reply.options().size()-1)/rows));int start=localPage*rows;
            for(int i=0;i<rows&&start+i<reply.options().size();i++){var field=reply.options().get(start+i);
                var row=BookButton.builder(text("edit.row","Edit: %s — %s",field.labelComponent(),field.detailComponent()),b->{choosingEdit=false;localPage=0;send("EDIT",field.key(),"",0);})
                        .bounds(left+8,87+i*ROW,w-16,20).tooltip(Tooltip.create(text("edit.row.help","Change this answer. Answers that depend on it are asked again; the review is rebuilt before you can apply."))).build().kind(BookButton.Kind.INDEX);
                rowButtons.add(addPageWidget(row));rowIds.put(row,field.id());}
            int y=pageHeight-61;
            control("previous",BookButton.builder(text("previous","Previous page"),b->{localPage--;rebuildWidgets();}).bounds(left+8,y,Math.min(125,third),20).build()).active=localPage>0;
            control("cancel_edit",BookButton.builder(text("edit.cancel","Back to review"),b->{choosingEdit=false;localPage=0;rebuildWidgets();}).bounds(left+w/3,y,w/3,20).build());
            control("next",BookButton.builder(text("next","Next page"),b->{localPage++;rebuildWidgets();}).bounds(left+w-Math.min(125,third)-8,y,Math.min(125,third),20).build()).active=(localPage+1)*rows<reply.options().size();
            if(focusedRow==null&&focusedControl==null&&!rowButtons.isEmpty())focusedRow=rowIds.get(rowButtons.get(0));
        }else{
            var next=nextStep();int panelHeight=pageHeight-109-(next.isPresent()?24:0);
            if (!initRealmReport(panelHeight)) {
                detail=addPageWidget(new MenuTextPanel(left+8,40,w-16,panelHeight,reply.titleComponent()).manuscript().beneathTitle());
                detail.setContent(withStatus(paragraphs(reply.detailComponent())));
            }
            next.ifPresent(step->control("next_step",BookButton.builder(text("next_step","Next step: %s",InteractionNetwork.component(step.get("label"))),b->{localPage=0;sendTask(step.get("task"),step.get("prefill"));})
                    .bounds(left+8,pageHeight-85,w-16,20).tooltip(Tooltip.create(text("next_step.help","Opens a related task. The server checks your access and every choice again."))).build()));
            int y=pageHeight-61,quarter=(w-40)/4;
            if(reply.mode().equals("error")&&lastSent!=null){
                control("check",BookButton.builder(text("check","Check this action"),b->send("CHECK",(actionRequest==null?lastSent.request():actionRequest).toString(),"",0)).bounds(left+8,y,third,20)
                        .tooltip(Tooltip.create(text("check.help","Asks for the outcome of the action you sent, without sending it again."))).build());
                control("copy",copyButton(left+w-8-third,y,third));
            }
            if(reply.mode().equals("unavailable")){
                String learn=reply.learnOrEmpty();
                var learnButton=control("learn",BookButton.builder(text("learn_more","Learn more in the Book"),b->openGuide(learn)).bounds(left+8,y,third,20)
                        .tooltip(Tooltip.create(text("learn_more.help","Opens the Book topic about this feature."))).build());learnButton.active=!learn.isEmpty();
                control("copy",copyButton(left+16+third,y,third));
            }
            if(reply.mode().equals("review")){
                boolean blocked="blocked".equals(reply.statusOrEmpty());
                boolean editable=!reply.options().isEmpty();
                int gap=8;
                int leftW=editable?third:blocked?third:0;
                if(editable)control("edit",BookButton.builder(text("edit","Edit an answer"),b->{choosingEdit=true;rebuildWidgets();}).bounds(left+8,y,third,20)
                        .tooltip(Tooltip.create(text("edit.help","Change one answer without starting over."))).build());
                if(blocked){
                    int checkX=editable?left+16+third:left+8;
                    int checkW=editable?(w-16-gap*2)/3:third;
                    control("check_requirements",BookButton.builder(text("review.recheck","Check again"),b->{localPage=0;open(reply.value());}).bounds(checkX,y,checkW,20)
                            .tooltip(Tooltip.create(text("review.recheck.help","Re-checks the requirements above without leaving this screen."))).build());
                    leftW=editable?third+checkW+gap:third;
                }
                Component action=reply.actionComponent().getString().isBlank()?text("apply","Apply reviewed action"):reply.actionComponent();
                int applyX=leftW>0?left+8+leftW+gap:left+w/2-100;
                int applyW=leftW>0?w-16-leftW-gap:200;
                var applyBtn=control("apply",BookButton.builder(action,b->send("APPLY","","",0)).bounds(applyX,y,applyW,20)
                        .tooltip(Tooltip.create(blocked
                                ?text("review.blocked","Meet the requirements listed above before confirming.")
                                :text("apply.help","Performs this action once, as reviewed above. The server checks everything again."))).build());
                applyBtn.active=!blocked;
            }
            if(reply.mode().equals("result")){
                String task=reply.value();
                String status=reply.statusOrEmpty();
                boolean canCheck=status.equals("waiting")||status.equals("unknown");
                boolean action=!status.equals("read");
                int cells=canCheck?5:4,cell=(w-16-8*(cells-1))/cells,at=0;
                if(canCheck)control("check",BookButton.builder(text("check","Check this action"),b->send("CHECK",(actionRequest==null?lastSent.request():actionRequest).toString(),"",0)).bounds(left+8+(cell+8)*at++,y,cell,20)
                        .tooltip(Tooltip.create(text("check.help","Asks for the outcome of the action you sent, without sending it again."))).build()).active=lastSent!=null;
                control("again",BookButton.builder(action?text("again","Same task again"):text("again.refresh","Refresh report"),b->{localPage=0;open(task);}).bounds(left+8+(cell+8)*at++,y,cell,20).build()).active=!task.isEmpty();
                control("related",BookButton.builder(text("related","Related tasks"),b->{localPage=0;showRelated(task);}).bounds(left+8+(cell+8)*at++,y,cell,20).build()).active=!task.isEmpty();
                boolean pinned=ClientState.get().pinnedTask().map(task::equals).orElse(false);
                control("pin",BookButton.builder(pinned?text("pin.remove","Unpin"):text("pin.add","Pin to screen"),b->{PinnedTask.toggle(task);focusedControl="pin";rebuildWidgets();}).bounds(left+8+(cell+8)*at++,y,cell,20)
                        .tooltip(Tooltip.create(pinned?text("pin.remove.help","Stop showing this task at the top of your screen."):text("pin.add.help","Shows this task at the top of your screen until you unpin it. Pinning never runs it."))).build()).active=!task.isEmpty();
                boolean favorite=ClientState.get().favorite(task);
                control("favorite",BookButton.builder(favorite?text("favorite.remove","★ Favourite"):text("favorite.add","☆ Favourite"),b->{ClientState.get().toggleFavorite(task);focusedControl="favorite";rebuildWidgets();}).bounds(left+8+(cell+8)*at,y,w-16-(cell+8)*at,20)
                        .tooltip(Tooltip.create(favorite?text("favorite.remove.help","Remove this task from the favourites on your start view."):text("favorite.add.help","Show this task on your start view."))).build()).active=!task.isEmpty();
            }
        }
        // Help for the task on screen: the Book topic that explains it, returning here when closed.
        String taskId=reply.mode().equals("tasks")?"":reply.mode().equals("review")||reply.mode().equals("result")||reply.mode().equals("unavailable")?reply.value():lastTask;
        var topic=taskId==null||taskId.isEmpty()?Optional.<String>empty():dev.otectus.mcakingdoms.client.guide.GuideLibrary.topicForTask(taskId);
        if(topic.isPresent())control("help_topic",BookButton.builder(text("help.topic","Help"),b->openGuide(topic.get())).bounds(left+w-58,10,50,20)
                .tooltip(Tooltip.create(text("help.topic.tip","Opens the Book topic about this task; you return here when you close it."))).build());
        if (reply.mode().equals("tasks")) {
            control("index_book", BookButton.builder(text("index.book", "Book"), b -> openGuide("start_here")).bounds(left + w - 128, 10, 52, 20)
                    .tooltip(Tooltip.create(text("guide.help", "Opens the Book of Kingdoms here; you do not need to own the book."))).build());
            control("index_settings", BookButton.builder(text("settings", "Settings"), b -> minecraft.setScreen(new KingdomsSettingsScreen(this))).bounds(left + w - 72, 10, 64, 20)
                    .tooltip(Tooltip.create(text("settings.help", "Entry banner, start view, introduction and Book options, kept on this computer."))).build());
        }
        boolean backToParent=!reply.mode().equals("tasks")&&!reply.back()&&parent!=null;
        var back=control("back",BookButton.builder(listing&&reply.mode().equals("tasks")&&parent==null?text("start.open_hub","Kingdom Hub"):text("back","Back"),b->back()).bounds(left+8,pageHeight-32,third,20)
                .tooltip(Tooltip.create(reply.mode().equals("tasks")?text("start.button.help","Where you are, suggested next steps and your shortcuts."):backToParent?text("back.parent","Return to the previous screen."):text("back.help","The previous question; your answers are kept."))).build());
        back.visible=reply.mode().equals("tasks")||reply.back()||parent!=null||taskOrigin!=null;
        if (!reply.mode().equals("tasks") || !group.isEmpty() || !catalogueSearch.isEmpty() || !relatedPrefixes.isEmpty())
            control("all",BookButton.builder(text("all_tasks","All tasks"),b->{localPage=0;showUnavailable=false;allTasks();}).bounds(left+16+third,pageHeight-32,third,20).build());
        else if (reply.mode().equals("tasks"))
            control("unavailable_toggle", BookButton.builder(showUnavailable ? text("index.hide_unavailable", "Hide unavailable") : text("index.show_unavailable", "Show unavailable"),
                    b -> { showUnavailable = !showUnavailable; localPage = 0; focusedControl = "unavailable_toggle"; showCatalogue(); }).bounds(left + 16 + third, pageHeight - 32, third, 20).build());
        control("close",BookButton.builder(text("close","Close"),b->onClose()).bounds(left+24+2*third,pageHeight-32,third,20)
                .tooltip(Tooltip.create(parent==null?text("close.game","Return to the game. An action already sent still completes."):text("close.parent","Return to the previous screen. An action already sent still completes."))).build());
        if(pending!=null)children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast).forEach(widget->widget.active=false);
        restoreFocus(listing);
    }
    private boolean initRealmReport(int panelHeight) {
        if (!folio.spread() || !reply.mode().equals("result") || !reply.value().equals("realm.overview")) return false;
        List<Component> lines = reply.detailComponent().getSiblings();
        int local = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text
                    && text.getKey().equals(SETTLEMENT_REPORT_KEY)) { local = i; break; }
        }
        if (local < 1) return false;
        int paneWidth = (w - 36) / 2;
        detail = addPageWidget(new MenuTextPanel(left + 8, 40, paneWidth, panelHeight,
                text("realm_report.realm", "Realm report")).manuscript().beneathTitle());
        var realm = Component.empty();
        lines.subList(0, local).forEach(realm::append);
        detail.setContent(paragraphs(realm));
        var settlement = Component.empty();
        lines.subList(local, lines.size()).forEach(settlement::append);
        var localPane = addPageWidget(new MenuTextPanel(left + 28 + paneWidth, 40, paneWidth, panelHeight,
                text("realm_report.settlement", "Settlement report")).manuscript().beneathTitle());
        localPane.setContent(paragraphs(settlement));
        return true;
    }

    private void openGuide(String topic) {
        if (parent instanceof KingdomGuideScreen guide) {
            minecraft.setScreen(guide);
            if (topic != null && !topic.isEmpty()) guide.openTopic(topic);
        } else {
            minecraft.setScreen(new KingdomGuideScreen(this, topic));
        }
    }
    private Button copyButton(int x,int y,int width){
        return BookButton.builder(text("copy","Copy support details"),b->copySupportDetails()).bounds(x,y,width,20)
                .tooltip(Tooltip.create(text("copy.help","Copies versions, this task and its request reference to the clipboard for a bug report or an operator. Nothing is sent anywhere."))).build();
    }
    /** A result's outcome first, in words with a mark, so it never depends on colour or on parsing the message. */
    private List<Component> withStatus(List<Component> lines){
        if(reply==null||!reply.mode().equals("result"))return lines;
        Component status=switch(reply.statusOrEmpty()){
            case "done"->text("status.done","✓ Done: the server confirmed this action.");
            case "waiting"->text("status.waiting","… Waiting: the action is recorded and waits for another step. Use Check this action later.");
            case "refused"->text("status.refused","✗ Not done: the server refused it for the reason below.");
            case "unknown"->text("status.unknown","? Not confirmed: check its status before trying again.");
            default->null;};
        if(status==null)return lines;
        var out=new ArrayList<Component>();out.add(status.copy().withStyle(ChatFormatting.BOLD));out.addAll(lines);return out;
    }
    private void copySupportDetails(){
        var mod=net.neoforged.fml.ModList.get().getModContainerById("mcakingdoms").map(c->c.getModInfo().getVersion().toString()).orElse("?");
        var text=new StringBuilder();
        text.append("MCA: Kingdoms ").append(mod).append(" · Minecraft ").append(net.minecraft.SharedConstants.getCurrentVersion().getName())
                .append(" · NeoForge ").append(net.neoforged.neoforge.internal.versions.neoforge.NeoForgeVersion.getVersion()).append('\n');
        if(reply!=null){text.append("Page: ").append(reply.mode()).append(" · ").append(reply.titleText()).append('\n');
            if(!reply.value().isBlank()&&!reply.mode().equals("tasks"))text.append("Task: ").append(reply.value()).append('\n');
            if(!reply.statusOrEmpty().isEmpty())text.append("Status: ").append(reply.statusOrEmpty()).append('\n');}
        if(lastSent!=null)text.append("Request: ").append(actionRequest==null?lastSent.request():actionRequest).append('\n');
        if(reply!=null)text.append('\n').append(reply.detailText());
        minecraft.keyboardHandler.setClipboard(text.toString());notice=text("copy.done","Support details copied to the clipboard.");
        detail.setContent(withStatus(paragraphs(reply.detailComponent())));
    }
    /**
     * Default calm opening spread (U1): shows where the player is, who governs, and one real local event,
     * with strictly at most three buttons excluding Back and Close: primary action, Journal, and Index.
     */
    private void initStart(int third) {
        boolean compact = compactLayout();
        int panelTop = compact ? 31 : 35, footerReserve = compact ? 60 : 68;
        int startH = Math.max(40, pageHeight - panelTop - footerReserve);
        boolean columns = folio.spread();
        int panelWidth = columns ? (w - 40) / 2 : w - 16;
        startPanel = addPageWidget(new RichPanel(left + 8, panelTop, panelWidth, startH, text("start.title", "Start")).manuscript());

        List<RichPanel.Piece> storyPieces = new ArrayList<>();
        com.google.gson.JsonObject primaryJson = null;
        int journalCount = 0;

        try {
            var json = JsonParser.parseString(start.value()).getAsJsonObject();
            com.google.gson.JsonObject hub = json.has("hub") && json.get("hub").isJsonObject()
                    ? json.getAsJsonObject("hub") : new com.google.gson.JsonObject();
            com.google.gson.JsonObject pInfo = json.has("player") && json.get("player").isJsonObject()
                    ? json.getAsJsonObject("player") : new com.google.gson.JsonObject();
            com.google.gson.JsonObject hl = json.has("homeland") && json.get("homeland").isJsonObject()
                    ? json.getAsJsonObject("homeland") : null;

            Component heading = hub.has("heading") ? InteractionNetwork.component(hub.get("heading").getAsString())
                    : json.has("here") ? Component.literal(json.getAsJsonObject("here").get("name").getAsString())
                    : text("start.wild.heading", "Unsettled Wilds");
            Component governance = hub.has("governance") ? InteractionNetwork.component(hub.get("governance").getAsString()) : Component.empty();
            Component story = hub.has("story") ? InteractionNetwork.component(hub.get("story").getAsString()) : start.detailComponent();

            storyPieces.add(Pieces.heading("where_heading", heading));
            if (!governance.getString().isBlank()) storyPieces.add(Pieces.text("governance_line", governance));
            if (!story.getString().isBlank()) storyPieces.add(Pieces.text("story_line", story, Pieces.MUTED, 0));

            if (json.has("here")) {
                var here = json.getAsJsonObject("here");
                appendHomelandLines(storyPieces, hl, InteractionNetwork.component(here.get("kingdom").getAsString()));
                boolean hasRes = pInfo.has("hasResidence") && pInfo.get("hasResidence").getAsBoolean();
                boolean bedInHere = pInfo.has("bedInHere") && pInfo.get("bedInHere").getAsBoolean();
                boolean isRuler = pInfo.has("ruler") && pInfo.get("ruler").getAsBoolean();
                boolean isOfficial = pInfo.has("official") && pInfo.get("official").getAsBoolean();
                boolean isSoldier = pInfo.has("soldier") && pInfo.get("soldier").getAsBoolean();
                if (hasRes) {
                    String rName = pInfo.has("residenceName") ? pInfo.get("residenceName").getAsString() : "";
                    Component suffix = isRuler ? text("start.role.ruler", " · Ruler")
                            : isOfficial ? text("start.role.official", " · Official")
                            : isSoldier ? text("start.role.service", " · In service") : Component.empty();
                    storyPieces.add(Pieces.text("role_line", text("start.role.resident", "Home: %s%s", rName, suffix), Pieces.MUTED, 0));
                } else if (bedInHere) {
                    storyPieces.add(Pieces.text("role_line", text("start.role.bed", "Your bed is here, not yet recorded as your residence."), Pieces.MUTED, 0));
                }
            } else {
                appendHomelandLines(storyPieces, hl, null);
                if (json.has("pending") && json.get("pending").getAsBoolean()) {
                    storyPieces.add(Pieces.text("pending_line", text("start.nowhere.pending", "You are not inside a recognized settlement yet. A look at this area is on its way; check again in a few seconds."), Pieces.MUTED, 0));
                }
            }

            if (hub.has("primary") && hub.get("primary").isJsonObject()) {
                primaryJson = hub.getAsJsonObject("primary");
            }
            if (hub.has("journalCount")) {
                journalCount = Math.max(0, hub.get("journalCount").getAsInt());
            }
            if (journalCount > 0) {
                storyPieces.add(Pieces.text("journal_summary", text("hub.journal.other_matters", "%s other matter(s) recorded in your Journal.", journalCount), Pieces.MUTED, 0));
            }
        } catch (RuntimeException malformed) {
            storyPieces.add(Pieces.text("start_unreadable", text("start.unreadable", "The start view could not be read; use Index."), Pieces.MUTED, 0));
        }

        if (columns) {
            shortcutPanel = addPageWidget(new RichPanel(left + 32 + panelWidth, panelTop, panelWidth, startH, text("hub.heading", "Kingdom Hub")).manuscript());
            var rightPieces = new ArrayList<RichPanel.Piece>();
            if (folio.height() >= 280) rightPieces.add(BookIllustrations.TASKS.piece("landscape", Math.min(panelWidth - 16, 180)));
            rightPieces.add(Pieces.text("hub_hint", text("hub.search_hint", "Press / or open Index to search all tasks, the Book, and Settings."), Pieces.MUTED, 0));
            shortcutPanel.setPieces(rightPieces, shortcutsAnchor);
        }
        startPanel.setPieces(storyPieces, hubAnchor);

        // Action row (at most 3 controls apart from Back and Close): primary action, Journal, and Index.
        int actionY = pageHeight - (compact ? 54 : 61);
        if (primaryJson != null) {
            String kind = primaryJson.has("kind") ? primaryJson.get("kind").getAsString() : "task";
            String target = primaryJson.has("target") ? primaryJson.get("target").getAsString() : "settlement.here";
            String pf = primaryJson.has("prefill") ? primaryJson.get("prefill").getAsString() : "";
            Component label = InteractionNetwork.component(primaryJson.has("label") ? primaryJson.get("label").getAsString() : "notices");
            Component reason = InteractionNetwork.component(primaryJson.has("reason") ? primaryJson.get("reason").getAsString() : "");
            control("primary", BookButton.builder(label, b -> {
                if ("guide".equals(kind)) openGuide(target);
                else sendTask(target, pf);
            }).bounds(left + 8, actionY, third, 20).tooltip(reason.getString().isBlank() ? null : Tooltip.create(reason)).build());
        } else {
            control("primary", BookButton.builder(text("start.notices", "Read the village notices"), b -> open("settlement.here"))
                    .bounds(left + 8, actionY, third, 20).build());
        }

        Component journalLabel = journalCount > 0
                ? text("hub.journal_count", "Journal (%s)", journalCount)
                : text("hub.journal", "Journal");
        control("journal", BookButton.builder(journalLabel, b -> {
            saveHubPosition();
            showingJournal = true;
            rebuildWidgets();
        }).bounds(left + 16 + third, actionY, third, 20)
                .tooltip(Tooltip.create(text("hub.journal.help", "Obligations, letters, active jobs, place stories and your shortcuts."))).build());

        control("index", BookButton.builder(text("hub.index", "Index"), b -> {
            wantStart = false;
            allTasks();
        }).bounds(left + 24 + 2 * third, actionY, w - 32 - 2 * third, 20)
                .tooltip(Tooltip.create(text("hub.index.help", "Browse and search every authorized Kingdom Task, the Book of Kingdoms and Settings."))).build());

        int footerY = pageHeight - (compact ? 27 : 32);
        if (parent != null) {
            control("back", BookButton.builder(text("back", "Back"), b -> back()).bounds(left + 8, footerY, third, 20).build());
        }
        control("close", BookButton.builder(text("close", "Close"), b -> onClose()).bounds(left + 24 + 2 * third, footerY, third, 20).build());
        if (pending != null) children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast).forEach(widget -> widget.active = false);
    }

    /** Personal obligations, place stories, shortcuts, and destinations tucked behind the Start spread's Journal button. */
    private void initJournal(int third) {
        boolean compact = compactLayout();
        int panelTop = compact ? 31 : 35, footerReserve = compact ? 36 : 42;
        int panelH = Math.max(40, pageHeight - panelTop - footerReserve);
        boolean columns = folio.spread();
        int panelWidth = columns ? (w - 40) / 2 : w - 16;
        startPanel = addPageWidget(new RichPanel(left + 8, panelTop, panelWidth, panelH, text("journal.title", "Journal")).manuscript());

        List<RichPanel.Piece> leftPieces = new ArrayList<>();
        List<RichPanel.Piece> rightPieces = new ArrayList<>();
        boolean warfareRelevant = false;

        try {
            var json = JsonParser.parseString(start.value()).getAsJsonObject();
            if (json.has("here") && json.get("here").isJsonObject()) {
                var here = json.getAsJsonObject("here");
                warfareRelevant = here.has("warfareRelevant") && here.get("warfareRelevant").getAsBoolean();
            }
            com.google.gson.JsonObject hub = json.has("hub") && json.get("hub").isJsonObject()
                    ? json.getAsJsonObject("hub") : new com.google.gson.JsonObject();

            var obligationTargets = new ArrayList<RichPanel.Target>();
            var storyTargets = new ArrayList<RichPanel.Target>();
            if (hub.has("primary") && hub.get("primary").isJsonObject()) {
                addJournalTarget(hub.getAsJsonObject("primary"), obligationTargets, storyTargets);
            }
            if (hub.has("journal") && hub.get("journal").isJsonArray()) {
                for (var elem : hub.getAsJsonArray("journal")) {
                    if (elem.isJsonObject()) addJournalTarget(elem.getAsJsonObject(), obligationTargets, storyTargets);
                }
            }
            if (!obligationTargets.isEmpty()) {
                leftPieces.add(Pieces.heading("journal_obligations", text("journal.obligations", "Matters & correspondence")));
                leftPieces.add(Pieces.actions("journal_obl_list", obligationTargets));
            }
            if (!storyTargets.isEmpty()) {
                leftPieces.add(Pieces.heading("journal_story", text("journal.story", "Local notices & work")));
                leftPieces.add(Pieces.actions("journal_story_list", storyTargets));
            }
            if (leftPieces.isEmpty()) {
                leftPieces.add(Pieces.text("journal_empty", text("journal.empty", "No pending bills, correspondence or open notices right here."), Pieces.MUTED, 0));
            }

            var shortcutsTargetList = new ArrayList<RichPanel.Target>();
            shortcutsTargetList.addAll(journalShortcuts(ClientState.get().favoriteTasks()));
            for (var recent : journalShortcuts(ClientState.get().recentTasks())) {
                if (shortcutsTargetList.stream().noneMatch(t -> t.key().equals(recent.key()))) {
                    shortcutsTargetList.add(recent);
                }
            }
            if (!shortcutsTargetList.isEmpty()) {
                rightPieces.add(Pieces.heading("journal_shortcuts", text("start.favorites", "Your shortcuts")));
                rightPieces.add(Pieces.actions("journal_shortcut_actions", shortcutsTargetList));
            }

            var destList = new ArrayList<RichPanel.Target>();
            destList.add(Pieces.button("j_ledger", text("ledger.open", "Village Ledger"), text("ledger.open.help", "Browse known settlements in the Village Ledger."), () -> ClientPresentationState.openLedger(this), true));
            destList.add(Pieces.button("j_homelands", text("homelands", "Homelands"), text("homelands.help", "Opens the regional Homelands map and local frontier context."), () -> minecraft.setScreen(new HomelandsMapScreen(this)), true));
            destList.add(Pieces.button("j_guilds", Component.translatable("civic.mcakingdoms.title"), text("guilds.help", "Your guild memberships, progress and the services you qualify for."), () -> minecraft.setScreen(new GuildScreen(this)), true));
            if (warfareRelevant && json.has("here") && json.get("here").isJsonObject()) {
                var here = json.getAsJsonObject("here");
                try {
                    UUID sid = UUID.fromString(here.get("id").getAsString());
                    String sName = here.get("name").getAsString();
                    destList.add(Pieces.button("j_war_room", text("start.open_war_room", "Open War Room"), text("start.war_room.help", "Who controls it, current campaigns and civilian options."),
                            () -> minecraft.setScreen(new dev.otectus.mcakingdoms.client.warfare.WarRoomV2Screen(this, sid, sName)), true));
                } catch (IllegalArgumentException ignored) { }
            }
            destList.add(Pieces.button("j_guide", text("guide_book", "Book of Kingdoms"), text("guide.help", "Opens the Book of Kingdoms here; you do not need to own the book."), () -> openGuide("start_here"), true));
            boolean devOff = ClientRules.entry("development.mode").map(e -> "OFF".equalsIgnoreCase(e.value().getString())).orElse(true);
            if (devOff) {
                destList.add(Pieces.button("j_public_works",
                        text("start.public_works_off", "Public works (off)"),
                        text("start.public_works_off.help", "Public works are off on this server (development.mode=OFF). Server operators can enable OBSERVE, PROJECTS, MANAGED_GROWTH or FULL_ECONOMY in mcakingdoms-common.toml. Click to open the setup guide."),
                        () -> openGuide("settlement_development"), true));
            } else {
                destList.add(Pieces.button("j_public_works",
                        text("start.public_works", "Public works"),
                        text("start.public_works.help", "Inspect and fund settlement public works projects."),
                        () -> { showingJournal = false; open("development.overview"); }, true));
            }
            destList.add(Pieces.button("j_start", text("help.open", "Getting started"), text("help.open.tooltip", "First steps: what to read first, the two books and their recipes."), () -> { showingJournal = false; showHelp = true; rebuildWidgets(); }, true));
            destList.add(Pieces.button("j_features", text("start.features", "Features on this server"), text("start.features.help", "Which systems and companion mods this server has, and your own access."), () -> open("help.available"), true));
            destList.add(Pieces.button("j_rules", text("start.server_rules", "Server rules"), text("start.server_rules.help", "Read the server's active war, protection, economy and succession rules."), () -> minecraft.setScreen(new ServerRulesScreen(this)), true));
            destList.add(Pieces.button("j_settings", text("settings", "Settings"), text("settings.help", "Entry banner, start view, introduction and Book options, kept on this computer."), () -> minecraft.setScreen(new KingdomsSettingsScreen(this)), true));

            rightPieces.add(Pieces.heading("journal_destinations", text("journal.destinations", "Books, places & tools")));
            rightPieces.add(Pieces.actionGrid("journal_dest_list", destList));
        } catch (RuntimeException malformed) {
            leftPieces.add(Pieces.text("journal_err", text("start.unreadable", "The start view could not be read; use Index."), Pieces.MUTED, 0));
        }

        if (columns) {
            shortcutPanel = addPageWidget(new RichPanel(left + 32 + panelWidth, panelTop, panelWidth, panelH, text("journal.destinations", "Books, places & tools")).manuscript());
            shortcutPanel.setPieces(rightPieces, shortcutsAnchor);
        } else {
            leftPieces.addAll(rightPieces);
        }
        startPanel.setPieces(leftPieces, journalAnchor);

        int footerY = pageHeight - (compact ? 27 : 32);
        control("back", BookButton.builder(text("back", "Back"), b -> {
            if (startPanel != null) journalAnchor = startPanel.anchor();
            showingJournal = false;
            rebuildWidgets();
        }).bounds(left + 8, footerY, third, 20).build());
        control("index", BookButton.builder(text("hub.index", "Index"), b -> {
            showingJournal = false;
            wantStart = false;
            allTasks();
        }).bounds(left + 16 + third, footerY, third, 20).build());
        control("close", BookButton.builder(text("close", "Close"), b -> onClose()).bounds(left + 24 + 2 * third, footerY, third, 20).build());
    }

    private void addJournalTarget(com.google.gson.JsonObject item, List<RichPanel.Target> obligations, List<RichPanel.Target> stories) {
        String kind = item.has("kind") ? item.get("kind").getAsString() : "task";
        String target = item.has("target") ? item.get("target").getAsString() : "";
        if (target.isBlank()) return;
        String pf = item.has("prefill") ? item.get("prefill").getAsString() : "";
        Component label = InteractionNetwork.component(item.has("label") ? item.get("label").getAsString() : target);
        Component reason = InteractionNetwork.component(item.has("reason") ? item.get("reason").getAsString() : "");
        boolean pendingItem = item.has("pending") && item.get("pending").getAsBoolean();
        RichPanel.Target btn = Pieces.button("j:" + target, label, reason, () -> {
            showingJournal = false;
            if ("guide".equals(kind)) openGuide(target);
            else sendTask(target, pf);
        }, true);
        if (pendingItem) obligations.add(btn);
        else stories.add(btn);
    }

    private List<RichPanel.Target> journalShortcuts(List<String> ids) {
        var out = new ArrayList<RichPanel.Target>();
        for (String id : ids) {
            if (index != null) {
                index.stream().filter(e -> e.id().equals(id)).findFirst()
                        .ifPresent(e -> out.add(Pieces.button("shortcut:" + id, taskTitle(e),
                                e.unavailable().isEmpty() ? helpText(e) : InteractionNetwork.component(e.reason()),
                                () -> { showingJournal = false; open(id); }, true)));
            } else {
                out.add(Pieces.button("shortcut:" + id,
                        Component.translatableWithFallback("task.mcakingdoms." + id + ".title", id),
                        Component.translatableWithFallback("task.mcakingdoms." + id + ".help", ""),
                        () -> { showingJournal = false; open(id); }, true));
            }
        }
        return out;
    }
    private static void appendHomelandLines(List<RichPanel.Piece> pieces,com.google.gson.JsonObject hl,Component savedKingdom){
        if(hl==null)return;
        if(hl.has("mode")&&"HOMELANDS".equals(hl.get("mode").getAsString())&&hl.has("homelandKey")){
            boolean defined=!hl.has("homelandDefined")||hl.get("homelandDefined").getAsBoolean();
            String hlId=hl.has("homelandId")?hl.get("homelandId").getAsString():"";
            Component hlName=defined?Component.translatable(hl.get("homelandKey").getAsString())
                    :text("start.homeland.missing_def","Definition missing (%s)",hlId);
            boolean differs=hl.has("differsFromHomeland")&&hl.get("differsFromHomeland").getAsBoolean();
            if(savedKingdom!=null&&differs){
                pieces.add(Pieces.text("homeland_line",text("start.here.differing","%s settlement in the %s homeland.",savedKingdom,hlName),Pieces.MUTED,0));
            }else{
                pieces.add(Pieces.text("homeland_line",text("start.homeland","Homeland · %s",hlName),Pieces.MUTED,0));
            }
        }
        if(hl.has("governmentLines")&&hl.get("governmentLines").isJsonArray()){
            int idx=0;
            for(var elem:hl.getAsJsonArray("governmentLines")){
                pieces.add(Pieces.text("gov_line_"+(++idx),InteractionNetwork.component(elem.getAsString()),Pieces.MUTED,0));
            }
        }
        if(hl.has("controllerLines")&&hl.get("controllerLines").isJsonArray()){
            int idx=0;
            for(var elem:hl.getAsJsonArray("controllerLines")){
                pieces.add(Pieces.text("ctrl_line_"+(++idx),InteractionNetwork.component(elem.getAsString()),Pieces.MUTED,0));
            }
        }
        if(hl.has("externalPolitical")&&hl.get("externalPolitical").isJsonObject()){
            var ext=hl.getAsJsonObject("externalPolitical");
            int total=ext.has("totalChunks")?ext.get("totalChunks").getAsInt():0;
            String overlap=ext.has("overlap")?ext.get("overlap").getAsString():"";
            var names=new ArrayList<String>();
            if(ext.has("nations")&&ext.get("nations").isJsonArray()){
                for(var elem:ext.getAsJsonArray("nations")){
                    if(!elem.isJsonObject())continue;
                    var nj=elem.getAsJsonObject();
                    String nName=nj.has("name")?nj.get("name").getAsString():"";
                    int chunks=nj.has("chunks")?nj.get("chunks").getAsInt():0;
                    if(!nName.isBlank())names.add(total>0?nName+" ("+chunks+"/"+total+")":nName);
                }
            }
            if(!names.isEmpty()){
                pieces.add(Pieces.text("ext_pol_line",text("start.external_political",
                        "Warring Nations (%s, read-only): %s",overlap,String.join(", ",names)),Pieces.MUTED,0));
            }
        }
    }
    /** Shortcut buttons for task ids still in this server's authorized index; others (another server's) are skipped. */
    private List<RichPanel.Target> shortcuts(List<String> ids){
        var out=new ArrayList<RichPanel.Target>();if(index==null)return out;
        for(String id:ids)index.stream().filter(e->e.id().equals(id)).findFirst().ifPresent(e->out.add(Pieces.button("shortcut:"+id,taskTitle(e),e.unavailable().isEmpty()?helpText(e):InteractionNetwork.component(e.reason()),()->open(id),true)));
        return out;
    }
    private void initCategories(int third){
        boolean compact=compactLayout();
        int top=compact?46:56,half=(w-20)/2,footerY=pageHeight-32;
        record CatEntry(String key, Component label) {}
        var entries = new ArrayList<CatEntry>();
        var totals = new HashMap<String, Integer>();
        int matches = 0;
        var tokens = SearchText.tokens(catalogueSearch);
        if (index != null) for (var task : index) {
            if (rank(task, tokens) == SearchText.Rank.NONE) continue;
            totals.merge(task.group(), 1, Integer::sum);
            matches++;
        }
        entries.add(new CatEntry("", text("category.every", "All categories (%s)", matches)));
        for (String g : GROUPS) {
            int count = totals.getOrDefault(g, 0);
            if (count > 0 || g.equals(group)) entries.add(new CatEntry(g, text("category.row", "%s (%s)", groupLabel(g), count)));
        }
        int availRowsNoPager=Math.max(1,(footerY-4-top)/ROW);
        boolean paged=entries.size()>availRowsNoPager*2;
        int catRows=paged?Math.max(1,(footerY-28-top)/ROW):availRowsNoPager;
        int perPage=Math.max(2,catRows*2);
        int maxCatPage=Math.max(0,(entries.size()-1)/perPage);
        categoryPage=Math.max(0,Math.min(categoryPage,maxCatPage));
        int start=categoryPage*perPage;
        for(int i=0;i<perPage&&start+i<entries.size();i++){
            CatEntry cat=entries.get(start+i);
            var row=BookButton.builder(cat.label(),b->{group=cat.key();showingCategories=false;localPage=0;showCatalogue();})
                    .bounds(left+8+(i%2)*(half+4),top+(i/2)*ROW,half,20).build();
            row.selected(cat.key().equals(group));
            rowButtons.add(addPageWidget(row));rowIds.put(row,"group:"+cat.key());
        }
        if(paged){
            int py=footerY-24;
            control("previous",BookButton.builder(text("previous","Previous page"),b->{categoryPage=Math.max(0,categoryPage-1);rebuildWidgets();}).bounds(left+8,py,third,20).build()).active=categoryPage>0;
            control("next",BookButton.builder(text("next","Next page"),b->{categoryPage=Math.min(maxCatPage,categoryPage+1);rebuildWidgets();}).bounds(left+w-8-third,py,third,20).build()).active=categoryPage<maxCatPage;
        }
        control("back",BookButton.builder(text("back","Back"),b->{showingCategories=false;rebuildWidgets();}).bounds(left+8,footerY,third,20).build());
        control("close",BookButton.builder(text("close","Close"),b->onClose()).bounds(left+24+2*third,footerY,third,20).build());
        if(focusedRow==null&&focusedControl==null&&!rowButtons.isEmpty())focusedRow=rowIds.get(rowButtons.get(0));
    }
    private static Component groupLabel(String group){
        return switch(group){case "PLACES"->text("group.places","Places");case "GUILDS"->text("group.guilds","Guilds and jobs");case "GOVERNMENT"->text("group.government","Government");
            case "EXPLORATION"->text("group.exploration","Exploration");case "CONFLICT"->text("group.conflict","Conflict");case "WORLD_EVENTS"->text("group.world_events","World events");
            case "HELP"->text("group.help","Help");case "OPERATOR"->text("group.operator","Operator tools");default->Component.literal(group);};
    }
    /** The Getting started panel: what to do first, before any book is crafted. Entirely client text; actions still go through the server. */
    private void initHelp(int third){
        detail=addPageWidget(new MenuTextPanel(left+8,40,w-16,pageHeight-109,text("help.title","Getting started")).manuscript());
        detail.setContent(GettingStarted.paragraphs());
        int y=pageHeight-61,quarter=(w-40)/4;
        control("help_here",BookButton.builder(text("help.here","Read this settlement"),b->{showHelp=false;open("settlement.here");}).bounds(left+8,y,quarter,20)
                .tooltip(Tooltip.create(text("help.here.tooltip","Names the settlement you are standing in, if it is recognized."))).build());
        control("help_known",BookButton.builder(text("help.known","Your known settlements"),b->{showHelp=false;open("settlement.inspect");}).bounds(left+16+quarter,y,quarter,20)
                .tooltip(Tooltip.create(text("help.known.tooltip","Lists the settlements you have discovered or that are public."))).build());
        control("help_kingdom",BookButton.builder(text("help.kingdom","Read a kingdom"),b->{showHelp=false;open("kingdom.inspect");}).bounds(left+24+2*quarter,y,quarter,20)
                .tooltip(Tooltip.create(text("help.kingdom.tooltip","Describes a kingdom and how many of its settlements you know."))).build());
        control("help_book",BookButton.builder(text("help.book","First steps in the Book"),b->openGuide("start_here")).bounds(left+32+3*quarter,y,w-40-3*quarter,20)
                .tooltip(Tooltip.create(text("help.book.tooltip","Opens the Book's first steps, with both recipes; you do not need to own the book."))).build());
        control("controls",BookButton.builder(text("help.controls","Controls…"),b->minecraft.setScreen(new KeyBindsScreen(this,minecraft.options))).bounds(left+8,pageHeight-32,third,20)
                .tooltip(Tooltip.create(text("help.controls.tooltip","Opens Minecraft's key bindings; the Kingdom Tasks key is under MCA: Kingdoms."))).build());
        control("all",BookButton.builder(text("all_tasks","All tasks"),b->{showHelp=false;allTasks();}).bounds(left+16+third,pageHeight-32,third,20).build());
        control("close",BookButton.builder(text("close","Close"),b->onClose()).bounds(left+24+2*third,pageHeight-32,third,20).build());
        setInitialFocus(detail);
    }
    private Component emptyHeading(){
        if(!reply.value().isBlank())return text("empty.no_match","No matches");
        return reply.mode().equals("tasks")?text("empty.no_tasks","No tasks"):text("no_choices","No choices");
    }
    /** The next step offered by the server for this result, if any. */
    private Optional<Map<String,String>> nextStep(){
        if(reply==null||reply.nextOrEmpty().isBlank())return Optional.empty();
        try{var json=JsonParser.parseString(reply.nextOrEmpty()).getAsJsonObject();var out=new HashMap<String,String>();for(var key:List.of("task","prefill","label"))out.put(key,json.has(key)?json.get(key).getAsString():"");
            return out.get("task").isBlank()?Optional.empty():Optional.of(out);}catch(RuntimeException ignored){return Optional.empty();}
    }
    /**
     * Splits rendered text into paragraphs for the panel, keeping each part's style; translation happens on this client.
     * Blank lines are dropped: the panel already separates paragraphs, so they would only widen the gaps.
     */
    static List<Component> paragraphs(Component component){
        List<Component> lines=new ArrayList<>();MutableComponent[] line={Component.empty()};
        component.visit((style,piece)->{String[] parts=piece.split("\n",-1);for(int i=0;i<parts.length;i++){if(i>0){lines.add(line[0]);line[0]=Component.empty();}if(!parts[i].isEmpty())line[0].append(Component.literal(parts[i]).withStyle(style));}return Optional.empty();},Style.EMPTY);
        lines.add(line[0]);
        var kept=lines.stream().filter(paragraph->!paragraph.getString().isBlank()).toList();
        return kept.isEmpty()?List.of(Component.empty()):kept;
    }
    private void search(){
        localPage=0;
        if(reply.mode().equals("tasks")||reply.mode().equals("start")){catalogueSearch=input.getValue();relatedPrefixes=Set.of();caret=input.getCursorPosition();highlight=caret;showCatalogue();return;}
        caret=input.getCursorPosition();highlight=caret;debounce=0;typedSearch=null;send("FILTER","",input.getValue(),0);
    }
    private void clearSearch(){if(input!=null)input.setValue("");caret=0;highlight=0;focusedControl="search_box";search();}
    private void open(String task){sendTask(task,"");}
    /** The task whose form is open, for its Help topic (review and result pages name it themselves). */
    private String lastTask="";
    private void sendTask(String task,String prefillJson){
        if(pending!=null)return;
        if (reply != null && (reply.mode().equals("tasks") || reply.mode().equals("start"))) {
            if (focusedRow == null) rememberFocus();
            taskOrigin = new TaskOrigin(reply, catalogueSearch, group, relatedPrefixes, localPage, focusedRow, focusedControl, caret, highlight);
            saveHubPosition();
            localPage = 0;
        }
        lastTask=task;showHelp=false;choosingEdit=false;showingCategories=false;lateRequest=null;pending=UUID.randomUUID();timeout=200;notice=null;typedSearch=null;
        // The opening screen's context (for example the settlement it shows) applies to every task opened from here.
        lastSent=new InteractionNetwork.Request(pending,InteractionNetwork.NONE,InteractionNetwork.NONE,"TASK",task,"",0,prefillJson==null||prefillJson.isBlank()?prefill:prefillJson);
        actionRequest=pending;ClientState.get().taskOpened(task);InteractionNetwork.send(lastSent);disable();
    }
    private void saveHubPosition() {
        if (startPanel == null) return;
        hubAnchor = startPanel.anchor();
        if (shortcutPanel != null) shortcutsAnchor = shortcutPanel.anchor();
        readingShortcuts = shortcutPanel != null && shortcutPanel.isFocused();
        hubTarget = (readingShortcuts ? shortcutPanel : startPanel).focusedTarget();
    }

    private void back() {
        if (showHelp || showingCategories || showingJournal) {
            showHelp = false;
            showingCategories = false;
            showingJournal = false;
            rebuildWidgets();
        } else if (pending != null) {
            onClose();
        } else if (reply != null && reply.back()) {
            localPage = 0;
            send("BACK", "", "", 0);
        } else if (taskOrigin != null) {
            TaskOrigin origin = taskOrigin;
            taskOrigin = null;
            reply = origin.reply();
            catalogueSearch = origin.query();
            group = origin.group();
            relatedPrefixes = origin.related();
            localPage = origin.page();
            focusedRow = origin.row();
            focusedControl = origin.control();
            caret = origin.caret();
            highlight = origin.highlight();
            rebuildWidgets();
        } else if (reply != null && reply.mode().equals("tasks") && parent == null) showStart();
        else onClose();
    }

    @Override public void removed() { saveHubPosition(); }

    private void allTasks(){saveHubPosition();taskOrigin=null;showingJournal=false;catalogueSearch="";relatedPrefixes=Set.of();group="";showHelp=false;choosingEdit=false;showingCategories=false;if(index!=null)showCatalogue();else send("INDEX","","",0);}
    private void showStart(){group="";relatedPrefixes=Set.of();showingJournal=false;showHelp=false;choosingEdit=false;showingCategories=false;if(start!=null){reply=start;rebuildWidgets();}else send("START","","",0);}
    private void showRelated(String task){relatedPrefixes=semanticGroupFor(task);catalogueSearch="";group="";showHelp=false;choosingEdit=false;showingCategories=false;if(index!=null)showCatalogue();else send("INDEX","","",0);}
    private static Set<String> semanticGroupFor(String task){
        if(task==null||task.isBlank())return Set.of();
        String p=task.contains(".")?task.substring(0,task.indexOf('.')+1):task;
        if(Set.of("citizen.","taxes.","justice.").contains(p))return Set.of("citizen.","taxes.","justice.","settlement.");
        if(Set.of("settlement.","townstead.","development.","realm.").contains(p)){
            if(task.equals("realm.muster")||task.equals("realm.army_home"))return Set.of("warfare.","protection.","transfer.","realm.","covert.");
            if(task.startsWith("realm.charter")||task.equals("realm.petition")||task.equals("realm.preset"))return Set.of("politics.","dynasty.","documents.","heraldry.","realm.");
            return Set.of("settlement.","townstead.","development.","realm.","jobs.");
        }
        if(Set.of("economy.","market.","waystones.","external.").contains(p))return Set.of("economy.","market.","jobs.","waystones.","taxes.");
        if(Set.of("civic.","organization.","jobs.").contains(p))return Set.of("civic.","organization.","jobs.","economy.");
        if(Set.of("politics.","dynasty.","documents.","heraldry.").contains(p))return Set.of("politics.","dynasty.","documents.","heraldry.");
        if(Set.of("warfare.","protection.","transfer.","covert.").contains(p))return Set.of("warfare.","protection.","transfer.","covert.","villages.");
        if(Set.of("evolution.","drama.","world.").contains(p))return Set.of("evolution.","drama.","world.");
        return Set.of(p);
    }
    private void send(String operation,String value,String search,int page){
        if(pending!=null)return;rememberFocus();if(operation.equals("TASK")){sendTask(value,"");return;}
        lateRequest=null;pending=UUID.randomUUID();timeout=200;notice=null;
        lastSent=new InteractionNetwork.Request(pending,reply==null?InteractionNetwork.NONE:reply.session(),reply==null?InteractionNetwork.NONE:reply.state(),operation,value,search,page,"");
        InteractionNetwork.send(lastSent);disable();
    }
    private void disable(){children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast).forEach(widget->widget.active=false);}
    private void rememberFocus(){
        GuiEventListener focused=getFocused();focusedRow=null;focusedControl=null;
        if(focused instanceof Button button&&rowIds.containsKey(button))focusedRow=rowIds.get(button);
        else if(focused==input&&input!=null){focusedControl="search_box";caret=input.getCursorPosition();highlight=caret;}
        else for(var entry:controls.entrySet())if(entry.getValue()!=null&&entry.getValue()==focused)focusedControl=entry.getKey();
    }
    /** After a rebuild, focus the same record (moving to its local page) or the same control; otherwise a predictable one. */
    private void restoreFocus(boolean listing){
        if(pending!=null)return;
        if(focusedRow!=null){
            String wanted=focusedRow;focusedRow=null;
            for(var entry:rowIds.entrySet())if(entry.getKey().visible&&wanted.equals(entry.getValue())){focus(entry.getKey());return;}
            if(reply!=null&&(listing||choosingEdit))for(int i=0;i<reply.options().size();i++){var option=reply.options().get(i);
                if(wanted.equals(option.id()==null?option.key():option.id())&&i/rows!=localPage){localPage=i/rows;focusedRow=wanted;rebuildWidgets();return;}}
            if(listing&&!rowButtons.isEmpty()){notice=text("focus.moved","The list changed; the entry you were on is no longer shown.");focus(rowButtons.get(0));return;}
        }
        if(focusedControl!=null){String role=focusedControl;focusedControl=null;
            if(role.equals("search_box")&&input!=null){focus(input);return;}
            var control=controls.get(role);if(control!=null&&control.active){focus(control);return;}
            if(!rowButtons.isEmpty()){focus(rowButtons.get(0));return;}}
        if(listing&&input!=null&&reply!=null&&(reply.mode().equals("tasks")||reply.mode().equals("choice")))setInitialFocus(input);
        else if(startPanel!=null)setInitialFocus(startPanel);
        else if(showingCategories&&!rowButtons.isEmpty())focus(rowButtons.get(0));
    }
    @Override public void setFocused(GuiEventListener widget) {
        // A button can rebuild synchronously on mouse-down. Keep the replacement's focus when vanilla returns
        // from the old button's click callback and tries to focus the detached widget.
        if (widget == null || children().contains(widget)) super.setFocused(widget);
    }

    private void focus(GuiEventListener widget){setFocused(widget);if(widget instanceof AbstractWidget w)w.setFocused(true);}
    private static Component taskTitle(IndexEntry entry){return Component.translatableWithFallback("task.mcakingdoms."+entry.id()+".title",entry.title().isEmpty()?entry.id():entry.title());}
    private static Component helpText(IndexEntry entry){return Component.translatableWithFallback("task.mcakingdoms."+entry.id()+".help",entry.help());}
    /** Builds the catalogue page locally from the authorized index: translated and English titles, goal phrases and categories, ranked title-first. */
    private void showCatalogue(){
        if(index==null){send("INDEX","","",0);return;}
        var tokens=SearchText.tokens(catalogueSearch);var ranked=new ArrayList<Map.Entry<Integer,InteractionNetwork.Option>>();
        int order=0;
        for(var entry:index){
            order++;
            if(!relatedPrefixes.isEmpty()&&relatedPrefixes.stream().noneMatch(entry.id()::startsWith))continue;
            if(!group.isEmpty()&&!entry.group().equals(group))continue;
            boolean unknown=entry.unavailable().equals("UNKNOWN");
            boolean unavailable=!entry.unavailable().isEmpty()&&!unknown;
            if(tokens.isEmpty()&&!showUnavailable&&(unavailable||"I".equals(entry.visibility())))continue;
            Component title=taskTitle(entry);
            Component category=Component.translatableWithFallback("task.mcakingdoms.category."+slug(entry.category()),entry.category());
            Component help=helpText(entry);
            var aliases=aliases(entry);
            var rank=rank(entry,tokens);
            if(rank==SearchText.Rank.NONE)continue;
            // AUD-14: "could not check" is neither available nor refused; the task opens and its service decides.
            Component label=unknown?text("unknown.row","%s — could not check here",title):unavailable?text("unavailable.row","%s — not available here",title):title;
            Component detailLine=unavailable||unknown?InteractionNetwork.component(entry.reason()):category.copy().append("\n").append(help);
            // Unavailable tasks sort below available title/alias matches so players see working options first.
            int score=SearchText.phrase(catalogueSearch,aliases)?-1:rank.ordinal();
            ranked.add(Map.entry(score*100_000+(unavailable?150_000:0)+("L".equals(entry.visibility())?10_000:0)+(entry.group().equals("OPERATOR")&&group.isEmpty()?1_000_000:0)+order,new InteractionNetwork.Option(entry.id(),InteractionNetwork.encode(label),InteractionNetwork.encode(detailLine),entry.consequential()&&!unavailable,entry.id())));
        }
        ranked.sort(Map.Entry.comparingByKey());
        var options=ranked.stream().map(Map.Entry::getValue).toList();
        Component body=options.isEmpty()&&!tokens.isEmpty()?text("catalogue.no_match","No tasks match “%s”. Try fewer or different words, or clear the search.",catalogueSearch)
                :options.isEmpty()&&!group.isEmpty()?text("catalogue.no_group","No tasks in %s are available to you.",groupLabel(group))
                :!relatedPrefixes.isEmpty()?text("catalogue.related","Tasks related to the one you just used. Use All tasks to see everything.")
                :text("catalogue.help","Choose a task. Search by what you want to do. No commands are entered or sent.");
        reply=new InteractionNetwork.Reply(UUID.randomUUID(),InteractionNetwork.NONE,InteractionNetwork.NONE,"tasks",InteractionNetwork.encode(text("catalogue.title","Kingdom Tasks")),InteractionNetwork.encode(body),options,catalogueSearch,0,false,false,false);
        rebuildWidgets();
    }
    private List<String> aliases(IndexEntry entry) {
        String aliasKey = "task.mcakingdoms." + entry.id() + ".aliases";
        var aliases = new ArrayList<String>();
        String translated = Component.translatableWithFallback(aliasKey, "").getString();
        if (!translated.isBlank()) aliases.add(translated);
        if (PlayerWords.isKey(aliasKey)) aliases.add(PlayerWords.text(aliasKey));
        return aliases;
    }

    private SearchText.Rank rank(IndexEntry entry, List<String> tokens) {
        if (!relatedPrefixes.isEmpty() && relatedPrefixes.stream().noneMatch(entry.id()::startsWith)) return SearchText.Rank.NONE;
        if (tokens.isEmpty()) return SearchText.rank(tokens, List.of(), List.of(), List.of(), List.of());
        String key = "task.mcakingdoms." + entry.id();
        String categoryKey = "task.mcakingdoms.category." + slug(entry.category());
        var other = new ArrayList<>(List.of(helpText(entry).getString(), english(key + ".help", entry.help()), groupLabel(entry.group()).getString()));
        if (operatorIndex) other.add(entry.id());
        return SearchText.rank(tokens, List.of(taskTitle(entry).getString(), english(key + ".title", entry.title())), aliases(entry),
                List.of(Component.translatableWithFallback(categoryKey, entry.category()).getString(), english(categoryKey, entry.category())), other);
    }

    private static String english(String key,String fallback){return PlayerWords.isKey(key)?PlayerWords.text(key):fallback==null?"":fallback;}
    private static String slug(String value){return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+","_").replaceAll("^_|_$","");}
    private void acceptIndex(InteractionNetwork.Reply value){
        try{var json=JsonParser.parseString(value.value()).getAsJsonObject();var out=new ArrayList<IndexEntry>();
            // Each distinct unavailability reason is sent once; an entry names it by its position.
            var reasons=json.has("reasons")?json.getAsJsonArray("reasons"):new com.google.gson.JsonArray();
            for(var element:json.getAsJsonArray("tasks")){var o=element.getAsJsonObject();
                String reason=o.has("q")?reasons.get(o.get("q").getAsInt()).getAsString():o.has("r")?o.get("r").getAsString():"";
                out.add(new IndexEntry(o.get("i").getAsString(),o.has("c")&&o.get("c").getAsBoolean(),o.has("t")?o.get("t").getAsString():"",o.get("g").getAsString(),o.has("h")?o.get("h").getAsString():"",
                        o.has("p")?o.get("p").getAsString():"HELP",o.has("x")?o.get("x").getAsInt():7,o.has("v")?o.get("v").getAsString():"A",o.has("a")?o.get("a").getAsString():"",reason,o.has("l")?o.get("l").getAsString():""));}
            index=List.copyOf(out);operatorIndex=json.has("operator")&&json.get("operator").getAsBoolean();
            var availability=new java.util.HashMap<String,String>();for(var e:index)availability.put(e.id(),e.unavailable().isEmpty()||e.unavailable().equals("UNKNOWN")?"":e.reason());
            PinnedTask.catalogue(availability,true);
        }catch(RuntimeException malformed){index=List.of();}
        if(wantStart){wantStart=false;send("START","","",0);return;}
        showCatalogue();
    }
    public static void receive(InteractionNetwork.Reply value){
        if(Minecraft.getInstance().screen instanceof KingdomActionsScreen screen&&(value.request().equals(screen.pending)||value.request().equals(screen.lateRequest))){
            screen.pending=null;screen.lateRequest=null;screen.timeout=0;
            if(value.mode().equals("index")){screen.acceptIndex(value);screen.announce();return;}
            if(value.mode().equals("start"))screen.start=value;
            if(!value.mode().equals("review"))screen.choosingEdit=false;
            // A record search answered for older text: keep what the player has typed since, and search again after the pause.
            if(value.mode().equals("choice")&&screen.typedSearch!=null&&screen.typedSearch.equals(value.value()))screen.typedSearch=null;
            screen.reply=value;screen.rebuildWidgets();screen.announce();
        }
    }
    /** Narrates a new page once: its title and step. Re-renders and unchanged replies say nothing. */
    private void announce(){
        if(reply==null)return;String key=reply.mode()+"|"+reply.titleText()+"|"+reply.step()+"|"+reply.detailText().hashCode()+"|"+reply.statusOrEmpty();
        if(key.equals(narrated))return;narrated=key;triggerImmediateNarration(false);
    }
    @Override public Component getNarrationMessage(){
        if(reply==null)return getTitle();
        var title=reply.titleComponent().copy();
        if(reply.steps()>0)title.append(". ").append(stepLabel());
        var status=withStatus(List.of());if(!status.isEmpty())title.append(". ").append(status.get(0));
        return title;
    }
    private Component stepLabel(){return reply.step()>=reply.steps()&&reply.mode().equals("review")?text("step.review","Review (step %s of %s)",reply.step(),reply.steps()):text("step","Step %s of %s",reply.step(),reply.steps());}
    @Override public void tick(){
        // A record search runs once typing pauses for 8 ticks; a reply for older text never replaces newer typing.
        if(debounce>0&&pending==null&&--debounce==0&&reply!=null&&reply.mode().equals("choice")&&input!=null&&!input.getValue().equals(reply.value())){
            caret=input.getCursorPosition();highlight=caret;focusedControl="search_box";send("FILTER","",input.getValue(),0);}
        if(pending!=null&&--timeout<=0){lateRequest=pending;pending=null;notice=text("timeout","No reply yet. Inspect current status before repeating an action.");reply=new InteractionNetwork.Reply(UUID.randomUUID(),reply==null?InteractionNetwork.NONE:reply.session(),reply==null?InteractionNetwork.NONE:reply.state(),"error",InteractionNetwork.encode(text("timeout.title","No result received yet")),InteractionNetwork.encode(text("timeout.body","No result received yet. Check this action before trying again; sending it again could repeat it.")),List.of(),"",0,false,false,false);rebuildWidgets();announce();}
    }
    @Override public boolean keyPressed(int key,int scan,int modifiers){
        if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_LEFT && (Screen.hasAltDown() || (modifiers & GLFW.GLFW_MOD_ALT) != 0)) {
            back();
            return true;
        }
        int row = rowButtons.indexOf(getFocused());
        if (showingCategories && row >= 0 && key >= GLFW.GLFW_KEY_RIGHT && key <= GLFW.GLFW_KEY_UP) {
            int next = row + switch (key) {
                case GLFW.GLFW_KEY_RIGHT -> 1;
                case GLFW.GLFW_KEY_LEFT -> -1;
                case GLFW.GLFW_KEY_DOWN -> 2;
                default -> -2;
            };
            if (next >= 0 && next < rowButtons.size()) focus(rowButtons.get(next));
            return true;
        }
        if(key==GLFW.GLFW_KEY_PAGE_UP||key==GLFW.GLFW_KEY_PAGE_DOWN){
            int dir=key==GLFW.GLFW_KEY_PAGE_DOWN?1:-1;
            if(getFocused() instanceof RichPanel panel) { panel.turnPage(dir); return true; }
            if(showingCategories&&controls.containsKey(dir<0?"previous":"next")){
                var btn=controls.get(dir<0?"previous":"next");if(btn!=null&&btn.active){btn.onPress();return true;}
            }
            if(listing()&&controls.containsKey(dir<0?"previous":"next")){
                var btn=controls.get(dir<0?"previous":"next");if(btn!=null&&btn.active){btn.onPress();return true;}
            }
            if(detail!=null){
                if(detail.keyPressed(key,scan,modifiers))return true;
            }
        }
        if(reply!=null&&reply.mode().equals("start")&&!showingJournal&&!showHelp&&!showingCategories&&pending==null){
            if(key==GLFW.GLFW_KEY_SLASH||(key==GLFW.GLFW_KEY_F&&(Screen.hasControlDown()||(modifiers&GLFW.GLFW_MOD_CONTROL)!=0))){
                focusedControl="search_box";wantStart=false;allTasks();return true;
            }
        }
        if(key==GLFW.GLFW_KEY_F&&(Screen.hasControlDown()||(modifiers&GLFW.GLFW_MOD_CONTROL)!=0)&&input!=null&&pending==null){focus(input);return true;}
        if((key==GLFW.GLFW_KEY_ENTER||key==GLFW.GLFW_KEY_KP_ENTER)&&input!=null&&input.isFocused()&&pending==null){if(reply.mode().equals("text"))send("NEXT",input.getValue(),"",0);else search();return true;}
        if(key==GLFW.GLFW_KEY_DOWN&&input!=null&&input.isFocused()&&!rowButtons.isEmpty()){setFocused(rowButtons.get(0));rowButtons.get(0).setFocused(true);input.setFocused(false);return true;}
        if(key==GLFW.GLFW_KEY_UP&&input!=null&&!rowButtons.isEmpty()&&getFocused()==rowButtons.get(0)){rowButtons.get(0).setFocused(false);setFocused(input);input.setFocused(true);return true;}
        return super.keyPressed(key,scan,modifiers);
    }
    private void updateTaskPreview(int mouseX, int mouseY) {
        if (taskPreview == null || pending != null) return;
        TaskPreview next = previews.get(getFocused());
        for (var entry : previews.entrySet()) {
            if (entry.getKey().isMouseOver(mouseX, mouseY) && !minecraft.getLastInputType().isKeyboard()) { next = entry.getValue(); break; }
        }
        if (next == null) next = visiblePreview == null ? previews.values().iterator().next() : visiblePreview;
        if (next.equals(visiblePreview)) return;
        visiblePreview = next;
        taskPreview.setMessage(next.label());
        taskPreview.setContent(paragraphs(next.body()));
    }

    private void paperTitle(GuiGraphics g,Component title,int y,int maxWidth){
        BookSkin.title(g,font,title,left+(w-maxWidth)/2,folio.y()+y,maxWidth);
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float partial){}
    @Override public void render(GuiGraphics g,int mx,int my,float partial){
        renderTransparentBackground(g);
        BookSkin.cover(g,folio.x(),folio.y(),folio.width(),folio.height(),false,BookSkin.Binding.TASKS);
        boolean compact=compactLayout();
        Component heading=reply==null?text("hub.title","Kingdom Hub"):showHelp?text("help.title","Getting started"):showingCategories?text("categories.title","Choose a category")
                :showingJournal?text("journal.title","Journal")
                :reply.mode().equals("start")?text("hub.heading","Kingdom Hub"):reply.steps()>0?reply.titleComponent().copy().append(" · ").append(stepLabel()):reply.titleComponent();
        int headingWidth=w-24-(controls.containsKey("help_topic")?100:0)-(controls.containsKey("index_book")?136:0);
        paperTitle(g,heading.copy().withStyle(ChatFormatting.BOLD),compact?13:18,Math.max(80,headingWidth));
        BookSkin.divider(g,left+8,folio.y()+(compact?26:30),w-16);
        BookSkin.divider(g,left+8,folio.y()+pageHeight-(compact?54:65),w-16);
        if(shortcutPanel!=null)g.fill(left+w/2,folio.y()+66,left+w/2+1,folio.y()+pageHeight-70,0x55000000|BookSkin.LINE);
        if(reply!=null&&!showHelp&&!showingCategories&&choosingEdit&&reply.mode().equals("review"))paperTitle(g,text("edit.choose","Choose the answer to change"),compact?58:67,w-24);
        updateTaskPreview(mx, my);
        if(listing() && !reply.mode().equals("tasks"))paperTitle(g,pending!=null?text("loading","Loading…"):notice!=null?notice:reply.multi()?text("hint.multi","Select choices, then use selections")
                :text("hint.choose","Choose an entry; arrow keys move, Enter selects"),compact?58:67,w-24);
        if (listing() && reply.mode().equals("tasks")) {
            int total = reply.options().size();
            Component scope = group.isEmpty() ? text("category.scope_all", "All categories") : groupLabel(group);
            paperTitle(g, text("catalogue.position", "%s · %s matches · Page %s of %s", scope, total, localPage + 1,
                    Math.max(1, (total + rows - 1) / rows)), compact ? 58 : 67, w - 24);
        }
        super.render(g,mx,my,partial);
        if(pending!=null&&lastSent!=null&&lastSent.operation().equals("APPLY")&&reply!=null){
            Component action=reply.actionComponent().getString().isBlank()?reply.titleComponent():reply.actionComponent();
            paperTitle(g,text("sending","Sending: %s…",action),pageHeight-76,w-24);
        }
    }
    @Override public void onClose(){minecraft.setScreen(parent);}
    @Override public boolean isPauseScreen(){return false;}
}
