package io.github.wojtacho.obsidian.mixin;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.WidgetTooltipHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Lets Obsidian's stand-in menu buttons show the tooltip of the button they replace. */
@Mixin(AbstractWidget.class)
public interface WidgetTooltipAccessor {
	@Accessor("tooltip")
	WidgetTooltipHolder obsidian$tooltip();
}
