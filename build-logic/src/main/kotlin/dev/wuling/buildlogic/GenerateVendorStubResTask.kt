package dev.wuling.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Generates minimal empty resource stubs for vendor resource names referenced by
 * `AndroidManifest.xml` when running APK-free host unit tests (`-Pwuling.noVendorSdk=true`).
 */
abstract class GenerateVendorStubResTask : DefaultTask() {

    @get:OutputDirectory
    abstract val resDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val root = resDir.get().asFile
        root.deleteRecursively()

        val valuesDir = File(root, "values").apply { mkdirs() }
        File(valuesDir, "vendor_stubs.xml").writeText(
            """
            <?xml version="1.0" encoding="utf-8"?>
            <resources>
                <integer name="google_play_services_version">12451000</integer>
                <style name="ArielTheme" parent="@android:style/Theme.Material.Light.NoActionBar" />
                <style name="TransparentTheme" parent="@android:style/Theme.Translucent.NoTitleBar" />
                <style name="ArielPopup" parent="@android:style/Theme.Material.Light.Dialog" />
                <style name="ArielTheme.SlideFloat.Bottom" parent="@android:style/Theme.Material.Light.Dialog" />
                <style name="MyDialogStyleBottom" parent="@android:style/Theme.Material.Light.Dialog" />
            </resources>
            """.trimIndent() + "\n",
        )

        val xmlDir = File(root, "xml").apply { mkdirs() }
        File(xmlDir, "accessory_filter_sdk.xml").writeText(
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources />\n",
        )
        File(xmlDir, "accessibility_service_config.xml").writeText(
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<accessibility-service xmlns:android=\"http://schemas.android.com/apk/res/android\" />\n",
        )
    }
}
