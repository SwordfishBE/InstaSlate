package net.instaslate.client;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class InstaSlateModMenuIntegration implements ModMenuApi {

    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        if (!FabricLoader.getInstance().isModLoaded("cloth-config")) {
            return parent -> notice(parent, "Install Cloth Config for Minecraft 26.4 to edit the configuration here. "
                    + "You can also edit config/instaslate.json and restart Minecraft or the server.");
        }
        if (!hasCompatibleClothConfig()) {
            return parent -> notice(parent, "This configuration menu requires Cloth Config 26.4 or newer. "
                    + "The installed older version cannot render this screen safely. "
                    + "Until then, edit config/instaslate.json and restart Minecraft or the server.");
        }

        return InstaSlateClothConfigScreen::create;
    }

    static boolean hasCompatibleClothConfig() {
        return FabricLoader.getInstance().getModContainer("cloth-config")
                .map(container -> isCompatibleClothConfigVersion(container.getMetadata().getVersion()))
                .orElse(false);
    }

    static boolean isCompatibleClothConfigVersion(Version version) {
        try {
            return VersionPredicate.parse(">=26.4-").test(version);
        } catch (VersionParsingException exception) {
            return false;
        }
    }

    private static Screen notice(Screen parent, String message) {
        return new AlertScreen(() -> Minecraft.getInstance().setScreenAndShow(parent),
                Component.literal("InstaSlate"), Component.literal(message));
    }
}
