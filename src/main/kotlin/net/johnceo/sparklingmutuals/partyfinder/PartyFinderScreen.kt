package net.johnceo.sparklingmutuals.partyfinder

import net.johnceo.sparklingmutuals.compat.*
import net.johnceo.sparklingmutuals.config.SettingsPalette
import net.johnceo.sparklingmutuals.config.ThemedButton
import net.johnceo.sparklingmutuals.hud.HudFonts
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

/** The same narrow Safari UI in every edition; no player stats or ticket filters. */
class PartyFinderScreen(private val parent:Screen?=null):Screen(Component.literal("Safari Party Finder")) {
 private var create=false
 private var mode=FinderMode.UNIQUE
 private var hotspot=false
 private var filter:FinderMode?=null
 private var hotspotOnly=false
 private var page=0
 private var previous=""
 private val panelWidth get()=(width-20).coerceIn(280,620)
 private val left get()=(width-panelWidth)/2
 private val top get()=18
 private val pageSize get()=((height-155)/42).coerceAtLeast(1)
 private fun button(label:String,x:Int,y:Int,w:Int,enabled:Boolean=true,action:()->Unit){
  addRenderableWidget(ThemedButton.builder(Component.literal(label)){action()}.bounds(x,y,w,20).build().apply{active=enabled})
 }
 override fun init(){
  button("Browse",left+10,top+27,60){create=false;page=0;rebuildWidgets()}
  button("Create / My Party",left+76,top+27,120){create=true;rebuildWidgets()}
  button("Refresh",left+panelWidth-74,top+27,64,!PartyFinder.busy){PartyFinder.refresh()}
  if(create){
   button("Mode: ${mode.label}",left+12,top+68,panelWidth-24){mode=FinderMode.entries[(mode.ordinal+1)%FinderMode.entries.size];rebuildWidgets()}
   button("${if(hotspot) "[x]" else "[ ]"} Hotspot party",left+12,top+96,panelWidth-24){hotspot=!hotspot;rebuildWidgets()}
   button(if(PartyFinder.hosting) "Update listing" else "List party",left+12,top+150,130,!PartyFinder.busy){PartyFinder.publish(mode,hotspot)}
   button("Remove listing",left+150,top+150,130,PartyFinder.hosting&&!PartyFinder.busy){PartyFinder.remove()}
  }else{
   val filterWidth=(panelWidth-40)/2
   button("${filter?.label ?: "All modes"}",left+12,top+56,filterWidth){filter=if(filter==null)FinderMode.entries.first() else FinderMode.entries.getOrNull(filter!!.ordinal+1);page=0;rebuildWidgets()}
   button("${if(hotspotOnly) "[x]" else "[ ]"} Hotspot only",left+20+filterWidth,top+56,panelWidth-32-filterWidth){hotspotOnly=!hotspotOnly;page=0;rebuildWidgets()}
   val rows=visible();val pages=((rows.size+pageSize-1)/pageSize).coerceAtLeast(1);page=page.coerceIn(0,pages-1)
   rows.drop(page*pageSize).take(pageSize).forEachIndexed{index,party->val y=top+88+index*42
    button("Join",left+panelWidth-118,y+5,52,party.members.size<4&&!PartyFinder.busy&&!PartyFinder.hosting&&PartyFinder.pending==null){PartyFinder.join(party)}
    button("Hide",left+panelWidth-62,y+5,50){PartyFinder.block(party);rebuildWidgets()}
   }
   button("<",left+12,height-57,24,page>0){page--;rebuildWidgets()}
   button(">",left+42,height-57,24,page+1<pages){page++;rebuildWidgets()}
   button("Cancel request",left+80,height-57,115,PartyFinder.pending!=null){PartyFinder.cancel();rebuildWidgets()}
  }
  button("Done",left+panelWidth-76,height-32,66){onClose()}
 }
 private fun visible()=PartyFinder.parties.filter{(filter==null||it.mode==filter!!.key)&&(!hotspotOnly||it.hotspot)}
 override fun tick(){
  val key="${PartyFinder.parties}:${PartyFinder.busy}:${PartyFinder.hosting}:${PartyFinder.pending?.id}"
  if(key!=previous){previous=key;rebuildWidgets()}
 }
 override fun extractRenderState(g:GuiGraphicsExtractor,mouseX:Int,mouseY:Int,delta:Float){
  g.fill(0,0,width,height,0xE0101218.toInt());g.fill(left,top,left+panelWidth,height-10,SettingsPalette.surface)
  g.text(HudFonts.font,title,left+12,top+10,SettingsPalette.accent,false)
  if(create){
   g.text(HudFonts.font,"Automatic invites while listed · up to 4 players",left+12,top+125,SettingsPalette.muted,false)
   if(height>270)g.text(HudFonts.font,"Mode and Hotspot apply after confirmed party joining.",left+12,top+180,SettingsPalette.muted,false)
  }else{
   visible().drop(page*pageSize).take(pageSize).forEachIndexed{index,party->val y=top+88+index*42
    g.fill(left+10,y,left+panelWidth-10,y+37,SettingsPalette.card)
    val label=FinderMode.from(party.mode)?.label ?: party.mode
    g.text(HudFonts.font,"${party.name} · ${party.members.size}/4",left+16,y+5,SettingsPalette.text,false)
    g.text(HudFonts.font,HudFonts.font.plainSubstrByWidth("$label${if(party.hotspot) " · Hotspot" else ""}",panelWidth-150),left+16,y+21,SettingsPalette.accent,false)
   }
   if(visible().isEmpty())g.text(HudFonts.font,"No matching parties listed.",left+16,top+94,SettingsPalette.muted,false)
  }
  g.text(HudFonts.font,HudFonts.font.plainSubstrByWidth(PartyFinder.status,panelWidth-105),left+12,height-23,SettingsPalette.muted,false)
  super.extractRenderState(g,mouseX,mouseY,delta)
 }
 override fun onClose(){minecraft.smSetScreen(parent)}
 override fun isPauseScreen()=false
 companion object {fun open(){val client=Minecraft.getInstance();client.smSetScreen(PartyFinderScreen(client.smScreen));PartyFinder.refresh()}}
}
