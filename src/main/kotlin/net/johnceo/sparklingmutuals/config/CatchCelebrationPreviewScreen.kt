package net.johnceo.sparklingmutuals.config

import net.johnceo.sparklingmutuals.compat.*
import net.johnceo.sparklingmutuals.hud.SpecialCatchAlert
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

internal class CatchCelebrationPreviewScreen(private val parent: Screen, private val recipe: CelebrationRecipe? = null) :
    Screen(Component.literal("Catch celebration preview")) {
    override fun init() {
        SpecialCatchAlert.preview(recipe)
        addRenderableWidget(ThemedButton.builder(Component.literal("Replay")) { SpecialCatchAlert.preview(recipe) }.bounds(width/2-104,height-30,100,20).build())
        addRenderableWidget(ThemedButton.builder(Component.literal("Back")) { onClose() }.bounds(width/2+4,height-30,100,20).build())
    }
    //? if >=26.4 {
    /*override fun extractRenderState(g: GuiGraphicsExtractor) {
        val mx = g.mouseX(); val my = g.mouseY(); val delta = g.partialTicks()
    *///? } else {
    override fun extractRenderState(g: GuiGraphicsExtractor,mx: Int,my: Int,delta: Float) {
    //? }
        g.fill(0,0,width,height,SettingsPalette.background)
        SpecialCatchAlert.render(g)
        //? if >=26.4 {
        /*super.extractRenderState(g)
        *///? } else {
        super.extractRenderState(g,mx,my,delta)
        //? }
    }
    override fun onClose() { SpecialCatchAlert.closePreview();minecraft.smSetScreen(parent) }
    override fun removed() { SpecialCatchAlert.closePreview();super.removed() }
    override fun isPauseScreen()=false
}
