package net.johnceo.sparklingmutuals.partyfinder

import net.johnceo.sparklingmutuals.compat.*
import net.johnceo.sparklingmutuals.config.SettingsPalette
import net.johnceo.sparklingmutuals.config.ThemedButton
import net.johnceo.sparklingmutuals.hud.HudFonts
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.ConfirmScreen
import net.minecraft.client.gui.components.EditBox
import net.minecraft.network.chat.Component

/** The same narrow Safari UI in every edition; no player stats or ticket filters. */
class PartyFinderScreen(private val parent:Screen?=null):Screen(Component.literal("Safari Party Finder")) {
 private var filter:FinderMode?=null
 private var hotspotOnly=false
 private var page=0
 private var previous=""
 private val panelWidth get()=(width-20).coerceIn(280,620)
 private val left get()=(width-panelWidth)/2
 private val top get()=18
 private val pageSize get()=((height-155)/57).coerceAtLeast(1)
 private fun button(label:String,x:Int,y:Int,w:Int,enabled:Boolean=true,action:()->Unit){
  addRenderableWidget(ThemedButton.builder(Component.literal(label)){action()}.bounds(x,y,w,20).build().apply{active=enabled})
 }
 override fun init(){
  button("Create / My Party",left+10,top+27,120){minecraft.smSetScreen(PartyFinderCreateScreen(this))}
   button("Refresh",left+panelWidth-74,top+27,64,!PartyFinder.busy){PartyFinder.refresh()}
   val filterWidth=(panelWidth-40)/2
   button("${filter?.label ?: "All modes"}",left+12,top+56,filterWidth){filter=if(filter==null)FinderMode.entries.first() else FinderMode.entries.getOrNull(filter!!.ordinal+1);page=0;rebuildWidgets()}
   button("${if(hotspotOnly) "[x]" else "[ ]"} Hotspot only",left+20+filterWidth,top+56,panelWidth-32-filterWidth){hotspotOnly=!hotspotOnly;page=0;rebuildWidgets()}
   val rows=visible();val pages=((rows.size+pageSize-1)/pageSize).coerceAtLeast(1);page=page.coerceIn(0,pages-1)
   rows.drop(page*pageSize).take(pageSize).forEachIndexed{index,party->val y=top+88+index*57
    button("Join",left+panelWidth-62,y+5,50,party.members.size<4&&!PartyFinder.busy&&!PartyFinder.hosting&&PartyFinder.pending==null){confirmJoin(party)}
   }
   button("<",left+12,height-57,24,page>0){page--;rebuildWidgets()}
   button(">",left+42,height-57,24,page+1<pages){page++;rebuildWidgets()}
   button("Cancel request",left+80,height-57,115,PartyFinder.pending!=null){PartyFinder.cancel();rebuildWidgets()}
  button("Done",left+panelWidth-76,height-32,66){onClose()}
 }
 private fun confirmJoin(party:FinderParty) {
  val labels=party.requirements.labels()
  if(labels.isEmpty()) { PartyFinder.join(party);return }
  minecraft.smSetScreen(ConfirmScreen({ accepted ->
   minecraft.smSetScreen(this)
   if(accepted && PartyFinder.parties.any { it.id==party.id && it.revision==party.revision }) PartyFinder.join(party)
  },Component.literal("Join ${party.name}"),Component.literal(labels.joinToString(" · ")),
   Component.literal("Request invite"),Component.literal("Cancel")))
 }
 fun showAllParties(){filter=null;hotspotOnly=false;page=0}
 private fun visible()=PartyFinder.parties.filter{(filter==null||it.mode==filter!!.key)&&(!hotspotOnly||it.hotspot)}
 override fun tick(){
  val key="${PartyFinder.parties}:${PartyFinder.busy}:${PartyFinder.hosting}:${PartyFinder.pending?.id}"
  if(key!=previous){previous=key;rebuildWidgets()}
 }
 //? if >=26.4 {
 /*override fun extractRenderState(g: GuiGraphicsExtractor) {
     val mouseX = g.mouseX(); val mouseY = g.mouseY(); val delta = g.partialTicks()
 *///? } else {
 override fun extractRenderState(g:GuiGraphicsExtractor,mouseX:Int,mouseY:Int,delta:Float){
 //? }
  g.fill(0,0,width,height,0xE0101218.toInt());g.fill(left,top,left+panelWidth,height-10,SettingsPalette.surface)
  g.text(HudFonts.font,title,left+12,top+10,SettingsPalette.accent,false)
   visible().drop(page*pageSize).take(pageSize).forEachIndexed{index,party->val y=top+88+index*57
    g.fill(left+10,y,left+panelWidth-10,y+52,SettingsPalette.card)
    val label=FinderMode.from(party.mode)?.label ?: party.mode
    g.text(HudFonts.font,"${party.name} · ${party.members.size}/4",left+16,y+5,SettingsPalette.text,false)
    g.text(HudFonts.font,HudFonts.font.plainSubstrByWidth("$label${if(party.hotspot) " · Hotspot" else ""}",panelWidth-90),left+16,y+21,SettingsPalette.accent,false)
    val requirements=party.requirements.labels()
    if(requirements.isNotEmpty())g.text(HudFonts.font,HudFonts.font.plainSubstrByWidth(requirements.joinToString(" · "),panelWidth-32),left+16,y+36,0xFFF1CA80.toInt(),false)
   }
   if(visible().isEmpty())g.text(HudFonts.font,"No matching parties listed.",left+16,top+94,SettingsPalette.muted,false)
  g.text(HudFonts.font,HudFonts.font.plainSubstrByWidth(PartyFinder.status,panelWidth-105),left+12,height-23,SettingsPalette.muted,false)
  //? if >=26.4 {
  /*super.extractRenderState(g)
  *///? } else {
  super.extractRenderState(g,mouseX,mouseY,delta)
  //? }
 }
 override fun onClose(){minecraft.smSetScreen(parent)}
 override fun isPauseScreen()=false
 companion object {fun open(){val client=Minecraft.getInstance();client.smSetScreen(PartyFinderScreen(client.smScreen));PartyFinder.refresh()}}
}

/** Separate listing editor; navigation happens only after the server accepts the listing. */
class PartyFinderCreateScreen(private val browser:PartyFinderScreen):Screen(Component.literal("Create My Party")) {
 private var mode=if(PartyFinder.hosting) PartyFinder.hostMode else FinderMode.UNIQUE
 private var hotspot=PartyFinder.hosting && PartyFinder.hostHotspot
 private var levelError=false
 private var levelText=if(PartyFinder.hosting) PartyFinder.hostRequirements.minimumLevel?.toString().orEmpty() else ""
 private val gear=if(PartyFinder.hosting) PartyFinder.hostRequirements.gear.toMutableSet() else mutableSetOf()
 private var previous=""
 private val panelWidth get()=(width-20).coerceIn(280,620)
 private val left get()=(width-panelWidth)/2
 private val top get()=18
 private fun button(label:String,x:Int,y:Int,w:Int,enabled:Boolean=true,action:()->Unit){
  addRenderableWidget(ThemedButton.builder(Component.literal(label)){action()}.bounds(x,y,w,20).build().apply{active=enabled})
 }
 override fun init(){
  button("Mode: ${mode.label}",left+12,top+28,panelWidth-24){mode=FinderMode.entries[(mode.ordinal+1)%FinderMode.entries.size];rebuildWidgets()}
  button("${if(hotspot) "[x]" else "[ ]"} Hotspot party",left+12,top+52,panelWidth-24){hotspot=!hotspot;rebuildWidgets()}
  addRenderableWidget(EditBox(minecraft.font,left+panelWidth-102,top+77,90,18,Component.literal("Minimum Safari Level")).apply {
   active=PartyFinder.requirementsSupported
   setMaxLength(10)

   setHint(Component.literal("Any level"))
   value=levelText
   setResponder { levelText=it;levelError=false }
  })
  FinderGear.entries.forEachIndexed { index, option ->
   val half=(panelWidth-30)/2
   button("${if(option in gear) "[x]" else "[ ]"} ${option.label}",left+12+(index%2)*(half+6),top+102+(index/2)*22,half,PartyFinder.requirementsSupported){
    if(!gear.add(option))gear.remove(option)
    rebuildWidgets()
   }
  }
  button(if(PartyFinder.hosting) "Update party" else "Create party",left+12,top+149,130,!PartyFinder.busy){
   val level=levelText.toIntOrNull()
   if(levelText.isNotEmpty() && (level==null || level<=0)){levelError=true;return@button}
   PartyFinder.publish(mode,hotspot,requirements=FinderRequirements(level,gear.toSet())){if(minecraft.smScreen === this){browser.showAllParties();minecraft.smSetScreen(browser);PartyFinder.refresh()}}
  }
  if(PartyFinder.hosting)button("Remove listing",left+150,top+149,130,!PartyFinder.busy){PartyFinder.remove();rebuildWidgets()}
  button("Back",left+panelWidth-76,height-32,66){onClose()}
 }
 override fun tick(){val key="${PartyFinder.busy}:${PartyFinder.hosting}:${PartyFinder.requirementsSupported}";if(key!=previous){previous=key;rebuildWidgets()}}
 //? if >=26.4 {
 /*override fun extractRenderState(g: GuiGraphicsExtractor) {
     val mouseX = g.mouseX(); val mouseY = g.mouseY(); val delta = g.partialTicks()
 *///? } else {
 override fun extractRenderState(g:GuiGraphicsExtractor,mouseX:Int,mouseY:Int,delta:Float){
 //? }
  g.fill(0,0,width,height,0xE0101218.toInt());g.fill(left,top,left+panelWidth,height-10,SettingsPalette.surface)
  g.text(HudFonts.font,title,left+12,top+10,SettingsPalette.accent,false)
  g.text(HudFonts.font,if(PartyFinder.requirementsSupported) "Minimum Safari Level" else "Requirements unavailable",left+12,top+82,SettingsPalette.muted,false)
  g.text(HudFonts.font,HudFonts.font.plainSubstrByWidth(if(levelError) "Enter a positive Safari level or leave it blank." else PartyFinder.status,panelWidth-105),left+12,height-23,SettingsPalette.muted,false)
  //? if >=26.4 {
  /*super.extractRenderState(g)
  *///? } else {
  super.extractRenderState(g,mouseX,mouseY,delta)
  //? }
 }
 override fun onClose(){minecraft.smSetScreen(browser)}
 override fun isPauseScreen()=false
}
