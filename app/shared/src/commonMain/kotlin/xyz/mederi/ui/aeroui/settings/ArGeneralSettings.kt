package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_settings_display_language
import mederi.app.shared.generated.resources.ar_settings_language_preview
import mederi.app.shared.generated.resources.ar_settings_motion_hint
import mederi.app.shared.generated.resources.ar_settings_motion_level
import mederi.app.shared.generated.resources.ar_settings_theme
import mederi.app.shared.generated.resources.ar_settings_theme_black
import mederi.app.shared.generated.resources.ar_settings_theme_hint
import mederi.app.shared.generated.resources.ar_settings_working_dir_hint
import mederi.app.shared.generated.resources.ar_settings_working_dir_save
import mederi.app.shared.generated.resources.ar_settings_working_dir_title
import mederi.app.shared.generated.resources.language_system
import mederi.app.shared.generated.resources.settings_appearance_title
import mederi.app.shared.generated.resources.settings_language_title
import mederi.app.shared.generated.resources.settings_motion_reduced
import mederi.app.shared.generated.resources.settings_motion_standard
import mederi.app.shared.generated.resources.settings_motion_title
import mederi.app.shared.generated.resources.theme_dark
import mederi.app.shared.generated.resources.theme_light
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.theme.AppLanguage
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArThemeMode

@Composable
internal fun ArGeneralSettings(
    theme: ArThemeMode,
    reducedMotion: Boolean,
    language: String,
    onCommand: (ArSettingsCommand) -> Unit,
    workingDirectory: String? = null,
    legacyDataDirectoryHint: Boolean = false,
    onSetWorkingDirectory: (String) -> Unit = {},
) {
    ArSettingsGroup(stringResource(Res.string.settings_appearance_title)) {
        ArSettingsRow(stringResource(Res.string.ar_settings_theme), stringResource(Res.string.ar_settings_theme_hint)) {
            ArSettingSegments(
                current = theme,
                choices = listOf(
                    SettingChoice(ArThemeMode.LIGHT, stringResource(Res.string.theme_light)),
                    SettingChoice(ArThemeMode.DARK, stringResource(Res.string.theme_dark)),
                    SettingChoice(ArThemeMode.BLACK, stringResource(Res.string.ar_settings_theme_black)),
                ),
                onSelect = { onCommand(ArSettingsCommand.SetTheme(it)) },
            )
        }
    }
    ArSettingsGroup(stringResource(Res.string.settings_motion_title)) {
        ArSettingsRow(stringResource(Res.string.ar_settings_motion_level), stringResource(Res.string.ar_settings_motion_hint)) {
            ArSettingSegments(
                current = reducedMotion,
                choices = listOf(
                    SettingChoice(false, stringResource(Res.string.settings_motion_standard)),
                    SettingChoice(true, stringResource(Res.string.settings_motion_reduced)),
                ),
                onSelect = { onCommand(ArSettingsCommand.SetReducedMotion(it)) },
            )
        }
    }
    ArSettingsGroup(stringResource(Res.string.settings_language_title)) {
        val systemLanguage = stringResource(Res.string.language_system)
        ArSettingsRow(stringResource(Res.string.ar_settings_display_language), stringResource(Res.string.ar_settings_language_preview)) {
            ArSettingChoiceMenu(
                selectedValue = AppLanguage.fromString(language).tag.orEmpty(),
                choices = AppLanguage.entries.map { SettingChoice(it.tag.orEmpty(), it.nativeName.ifEmpty { systemLanguage }) },
                onSelect = { onCommand(ArSettingsCommand.SetLanguage(it)) },
            )
        }
    }
    var dirDraft by remember(workingDirectory) {
        mutableStateOf(workingDirectory?.takeIf { it != "-" } ?: "")
    }
    ArSettingsGroup(stringResource(Res.string.ar_settings_working_dir_title)) {
        ArSettingsRow(stringResource(Res.string.ar_settings_working_dir_title), stringResource(Res.string.ar_settings_working_dir_hint))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArSettingsField(
                value = dirDraft,
                onValueChange = { dirDraft = it },
                label = stringResource(Res.string.ar_settings_working_dir_title),
                modifier = Modifier.weight(1f),
            )
            ArButton(
                text = stringResource(Res.string.ar_settings_working_dir_save),
                variant = ArButtonVariant.OUTLINE,
                enabled = dirDraft.isNotBlank() && dirDraft.trim() != (workingDirectory ?: ""),
                onClick = { onSetWorkingDirectory(dirDraft.trim()) },
            )
        }
        ArWorkingDirectoryHints(path = dirDraft, legacyDataDirectoryHint = legacyDataDirectoryHint)
    }
}
