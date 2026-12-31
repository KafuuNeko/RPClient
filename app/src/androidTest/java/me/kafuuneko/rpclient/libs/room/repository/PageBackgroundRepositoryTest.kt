package me.kafuuneko.rpclient.libs.room.repository

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.appearance.BackgroundImageRuntime
import me.kafuuneko.rpclient.libs.appearance.BackgroundPage
import me.kafuuneko.rpclient.libs.appearance.PageBackground
import me.kafuuneko.rpclient.libs.appearance.PageSurfaceKind
import me.kafuuneko.rpclient.libs.character.CharacterCardMapper
import me.kafuuneko.rpclient.libs.media.ImageCropCodec
import me.kafuuneko.rpclient.libs.regex.RegexScriptCodec
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.model.ImageCropSelection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/** 在隔离文件目录和真实 Room 中验证背景引用的提交、去重与回滚。 */
@RunWith(AndroidJUnit4::class)
class PageBackgroundRepositoryTest {
    private lateinit var mDatabase: AppDatabase
    private lateinit var mDirectory: File
    private lateinit var mFiles: FileRepository
    private lateinit var mBackgrounds: PageBackgroundRepository

    /** 测试仅使用临时目录，不接触应用的已保存背景。 */
    @Before
    fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        mDirectory = File(base.cacheDir, "background-test-${UUID.randomUUID()}").apply { mkdirs() }
        val context = object : ContextWrapper(base) {
            override fun getDir(name: String, mode: Int): File =
                File(mDirectory, name).apply { mkdirs() }
        }
        mDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        mFiles = FileRepository(context, mDatabase)
        mBackgrounds = PageBackgroundRepository(mDatabase, mFiles)
    }

    /** 关闭独立数据库并移除本测试文件。 */
    @After
    fun tearDown() {
        mDatabase.close()
        mDirectory.deleteRecursively()
    }

    /** 两页使用同图时共享物理字节，但删除一页不能使另一页失效。 */
    @Test
    fun independentOwnersShareHashWithoutSharingDeletion() = runBlocking {
        val first =
            mFiles.prepareStream("chat", ByteArrayInputStream("image".toByteArray()), "image/png")
        val second =
            mFiles.prepareStream("group", ByteArrayInputStream("image".toByteArray()), "image/png")
        assertEquals(first.file.hash, second.file.hash)
        assertNotEquals(first.file.uuid, second.file.uuid)
        mBackgrounds.save(PageBackground(BackgroundPage.Chat), first)
        mBackgrounds.save(PageBackground(BackgroundPage.Group), second)
        // 恢复其中一页默认，只释放该页索引，共享物理文件仍能读取。
        mBackgrounds.save(
            value = PageBackground(
                page = BackgroundPage.Chat,
                topBarOpacity = 0.1f,
                bottomBarOpacity = 0.4f,
                bubbleOpacity = 0.7f,
            ),
            prepared = null,
        )
        val withoutImage = mBackgrounds.observe(BackgroundPage.Chat).first()
        assertNull(withoutImage.fileUuid)
        assertEquals(0.1f, withoutImage.topBarOpacity)
        assertEquals(0.4f, withoutImage.bottomBarOpacity)
        assertEquals(0.7f, withoutImage.bubbleOpacity)
        assertNull(mFiles.getFileEntity(first.file.uuid))
        assertEquals(second.file.uuid, mBackgrounds.observe(BackgroundPage.Group).first().fileUuid)
        mFiles.withFileLease(second.file.uuid) { file -> assertEquals("image", file.readText()) }
        mBackgrounds.save(value = PageBackground(BackgroundPage.Group), prepared = null)
        assertTrue(
            File(mDirectory, "repository").listFiles().orEmpty()
                .none { fileValue -> fileValue.name == first.file.hash })
    }

    /** 未持有当前页索引的旧草稿不能覆盖配置，也不能删除其他页资源。 */
    @Test
    fun rejectedReferenceLeavesPreviousBackgroundIntact() = runBlocking {
        val prepared = mFiles.prepareStream(
            "story",
            ByteArrayInputStream("original".toByteArray()),
            "image/png"
        )
        mBackgrounds.save(PageBackground(page = BackgroundPage.Story, blur = 73), prepared)
        val failure = runCatching {
            mBackgrounds.save(
                value = PageBackground(page = BackgroundPage.Story, fileUuid = "stale", blur = 0),
                prepared = null,
            )
        }.exceptionOrNull()
        assertNotNull(failure)
        // 失效引用不能覆盖已有背景参数，也不能触发原图回收。
        val restored = mBackgrounds.observe(BackgroundPage.Story).first()
        assertEquals(73, restored.blur)
        assertEquals(prepared.file.uuid, restored.fileUuid)
        mFiles.withFileLease(prepared.file.uuid) { file ->
            assertEquals(
                "original",
                file.readText()
            )
        }
    }

    /** 替换背景成功后旧文件被回收，新图和全部参数一起生效。 */
    @Test
    fun replacementCommitsParametersAndReleasesOldIndex() = runBlocking {
        val first =
            mFiles.prepareStream("draft", ByteArrayInputStream("old".toByteArray()), "image/png")
        val next =
            mFiles.prepareStream("draft", ByteArrayInputStream("new".toByteArray()), "image/png")
        mBackgrounds.save(PageBackground(BackgroundPage.Chat), first)
        mBackgrounds.save(
            value = PageBackground(
                page = BackgroundPage.Chat,
                blur = 100,
                focalX = 0.2f,
                topBarBlur = 20,
                bottomBarBlur = 40,
                bubbleBlur = 60,
                contentBlur = 80,
            ),
            prepared = next,
        )
        // 替换提交后旧索引应已释放，新图与显示参数应同时可读。
        assertNull(mFiles.getFileEntity(first.file.uuid))
        val settings = mBackgrounds.observe(BackgroundPage.Chat).first()
        assertEquals(100, settings.blur)
        assertEquals(0.2f, settings.focalX)
        assertEquals(20, settings.topBarBlur)
        assertEquals(40, settings.bottomBarBlur)
        assertEquals(60, settings.bubbleBlur)
        assertEquals(80, settings.contentBlur)
        mFiles.withFileLease(next.file.uuid) { file -> assertEquals("new", file.readText()) }
    }

    /** 栏位模糊在不透明时不读取源图，启用后只模糊指定栏位并保持全局底图清晰。 */
    @Test
    fun surfaceBlurSkipsOpaqueLayersAndKeepsBaseImageUnchanged() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val context = object : ContextWrapper(base) {
            override fun getCacheDir(): File = File(mDirectory, "cache").apply { mkdirs() }
        }
        val runtime = BackgroundImageRuntime(context, mFiles)
        val settings = PageBackground(
            page = BackgroundPage.Chat,
            fileUuid = "not-read-while-opaque",
            blur = 0,
            topBarBlur = 100,
            bottomBarBlur = 100,
            bubbleBlur = 100,
        )
        // 无效引用也不会触发读取，证明不透明栏位在像素处理之前已被跳过。
        assertTrue(runtime.renderSurfaces(settings).isEmpty())
        val pixels = IntArray(256 * 256) { index ->
            if ((index % 256 / 4 + index / 256 / 4) % 2 == 0) Color.BLACK else Color.WHITE
        }
        val source = Bitmap.createBitmap(pixels, 256, 256, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream().use { byteArrayOutputStream ->
            source.compress(Bitmap.CompressFormat.PNG, 100, byteArrayOutputStream)
            byteArrayOutputStream.toByteArray()
        }
        source.recycle()
        val prepared = mFiles.prepareStream("blur-test", ByteArrayInputStream(bytes), "image/png")
        try {
            val active = settings.copy(fileUuid = prepared.file.uuid, bubbleOpacity = 0.5f)
            val clear = requireNotNull(
                runtime.render(
                    settings = active,
                    prepared = prepared,
                    preview = true
                )
            )
            val surfaces =
                runtime.renderSurfaces(settings = active, prepared = prepared, preview = true)
            assertEquals(setOf(PageSurfaceKind.Bubble), surfaces.keys)
            val blurred = requireNotNull(surfaces[PageSurfaceKind.Bubble])
            val value = Color.red(blurred.getPixel(128, 128))
            assertTrue(value in 30..225)
            assertEquals(Color.BLACK, clear.getPixel(128, 128))
            assertTrue(
                runtime.renderSurfaces(
                    settings = active.copy(bubbleBlur = 0),
                    prepared = prepared,
                    preview = true,
                ).isEmpty(),
            )
        } finally {
            mFiles.releasePrepared(prepared)
        }
    }

    /** 裁剪预览可读取选中的源图，最终背景按同一矩形选区旋转后暂存。 */
    @Test
    fun cropPreviewAndBackgroundImportUseTheSameOrientedSelection() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val context = object : ContextWrapper(base) {
            override fun getCacheDir(): File = File(mDirectory, "crop-cache").apply { mkdirs() }
        }
        val runtime = BackgroundImageRuntime(context, mFiles)
        val source = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        val sourceFile = File(mDirectory, "crop-source.png")
        // 左右两种颜色可同时校验旋转方向和矩形宽高，避免只验证文件是否存在。
        for (y in 0 until source.height) {
            for (x in 0 until source.width) source.setPixel(
                x,
                y,
                if (x < 40) Color.RED else Color.BLUE
            )
        }
        sourceFile.outputStream().use { source.compress(Bitmap.CompressFormat.PNG, 100, it) }
        source.recycle()
        val uri = Uri.fromFile(sourceFile)
        val preview = requireNotNull(ImageCropCodec(context).loadBitmapForCrop(uri))
        try {
            assertEquals(80, preview.width)
            assertEquals(40, preview.height)
            assertEquals(Color.RED, preview.getPixel(10, 10))
        } finally {
            preview.recycle()
        }
        val prepared = runtime.prepare(
            owner = "crop-test",
            uri = uri,
            selection = ImageCropSelection(0.5f, 0.5f, 0.5f, 1f, rotationDegrees = 90),
        )
        try {
            val output = requireNotNull(
                runtime.render(
                    settings = PageBackground(
                        BackgroundPage.General,
                        fileUuid = prepared.file.uuid,
                        blur = 0
                    ),
                    prepared = prepared,
                )
            )
            assertEquals(20, output.width)
            assertEquals(80, output.height)
            assertEquals(Color.RED, output.getPixel(10, 10))
            assertEquals(Color.BLUE, output.getPixel(10, 60))
        } finally {
            mFiles.releasePrepared(prepared)
        }
    }

    /** 图片继承不复制索引；显式开关控制图片回退与全部参数，关闭时全零参数也保持独立。 */
    @Test
    fun generalInheritancePreservesIndependentImagesAndRawSettings() = runBlocking {
        val commonImage = mFiles.prepareStream(
            "general",
            ByteArrayInputStream("common".toByteArray()),
            "image/png"
        )
        val ownImage =
            mFiles.prepareStream("own", ByteArrayInputStream("own".toByteArray()), "image/png")
        val common = PageBackground(
            page = BackgroundPage.General,
            opacity = 0.4f,
            topBarOpacity = 0.2f,
            bottomBarOpacity = 0.6f,
            contentBlur = 60,
            topBarBlur = 20,
            bottomBarBlur = 40,
        )
        mBackgrounds.save(common, commonImage)
        // 缺省页读取同一套区域值，但持久化原始配置仍为空，不能生成跨页文件引用。
        for (page in listOf(BackgroundPage.Chat, BackgroundPage.Group, BackgroundPage.Story)) {
            val inherited = mBackgrounds.observeEffective(page).first()
            assertEquals(commonImage.file.uuid, inherited.fileUuid)
            assertEquals(0.4f, inherited.bubbleOpacity)
            assertEquals(0.4f, inherited.opacity)
            assertEquals(60, inherited.bubbleBlur)
            assertEquals(60, inherited.contentBlur)
            assertNull(mBackgrounds.observe(page).first().fileUuid)
        }
        mBackgrounds.save(
            PageBackground(
                page = BackgroundPage.Chat,
                blur = 17,
                scrim = 0.1f,
                focalX = 0.2f
            ), ownImage
        )
        val inheritedWithOwnImage = mBackgrounds.observeEffective(BackgroundPage.Chat).first()
        assertEquals(ownImage.file.uuid, inheritedWithOwnImage.fileUuid)
        assertEquals(common.blur, inheritedWithOwnImage.blur)
        assertEquals(common.scrim, inheritedWithOwnImage.scrim)
        assertEquals(common.focalX, inheritedWithOwnImage.focalX)
        assertEquals(20, inheritedWithOwnImage.topBarBlur)
        // 关闭跟随时保留独立参数，即使区域值全零也不隐式重新跟随。
        val raw = mBackgrounds.observe(BackgroundPage.Chat).first()
        mBackgrounds.save(value = raw.copy(followGeneral = false), prepared = null)
        val independent = mBackgrounds.observeEffective(BackgroundPage.Chat).first()
        assertEquals(1f, independent.bubbleOpacity)
        assertEquals(17, independent.blur)
        assertEquals(0.2f, independent.focalX)
        assertEquals(
            false,
            PageBackgroundRepository(mDatabase, mFiles).observe(BackgroundPage.Chat)
                .first().followGeneral,
        )
        mBackgrounds.save(value = raw, prepared = null)
        val commonRaw = mBackgrounds.observe(BackgroundPage.General).first()
        mBackgrounds.save(value = commonRaw.copy(opacity = 0.7f), prepared = null)
        assertEquals(0.7f, mBackgrounds.observeEffective(BackgroundPage.Chat).first().bubbleOpacity)
        assertEquals(1f, mBackgrounds.observe(BackgroundPage.Chat).first().bubbleOpacity)
        // 删除通用图片不会影响独立图片的生命周期，也不会留下继承者的悬挂索引。
        mBackgrounds.save(value = commonRaw.copy(fileUuid = null), prepared = null)
        assertNull(mBackgrounds.observeEffective(BackgroundPage.Group).first().fileUuid)
        assertNull(mFiles.getFileEntity(commonImage.file.uuid))
        mFiles.withFileLease(ownImage.file.uuid) { file -> assertEquals("own", file.readText()) }
    }

    /** 三类页面关闭跟随后清图均保持无图，重新开启后恢复继承且不占用通用图片索引。 */
    @Test
    fun clearingIndependentImagesDoesNotFallBackToGeneral() = runBlocking {
        // 通用图片始终保留，确保清图后没有借用它或误删它。
        val common = mFiles.prepareStream(
            ownerId = "general",
            input = ByteArrayInputStream("common".toByteArray()),
            mimeType = "image/png",
        )
        mBackgrounds.save(
            value = PageBackground(page = BackgroundPage.General, blur = 60),
            prepared = common,
        )
        for (page in listOf(BackgroundPage.Chat, BackgroundPage.Group, BackgroundPage.Story)) {
            val own = mFiles.prepareStream(
                ownerId = page.key,
                input = ByteArrayInputStream("own".toByteArray()),
                mimeType = "image/png",
            )
            mBackgrounds.save(
                value = PageBackground(page = page, blur = 17, followGeneral = false),
                prepared = own,
            )
            assertEquals(own.file.uuid, mBackgrounds.observeEffective(page).first().fileUuid)

            // 清图后仍使用独立参数，重新创建仓库也不能恢复通用图片。
            val raw = mBackgrounds.observe(page).first()
            mBackgrounds.save(value = raw.copy(fileUuid = null), prepared = null)
            val cleared = PageBackgroundRepository(mDatabase, mFiles).observeEffective(page).first()
            assertNull(cleared.fileUuid)
            assertEquals(17, cleared.blur)
            assertNull(mFiles.getFileEntity(own.file.uuid))

            // 重新开启跟随只恢复显示继承，不向独立配置写入通用图片引用。
            mBackgrounds.save(
                value = raw.copy(fileUuid = null, followGeneral = true),
                prepared = null,
            )
            val inherited = mBackgrounds.observeEffective(page).first()
            assertEquals(common.file.uuid, inherited.fileUuid)
            assertEquals(60, inherited.blur)
            assertNull(mBackgrounds.observe(page).first().fileUuid)
        }
        mFiles.withFileLease(common.file.uuid) { file -> assertEquals("common", file.readText()) }
    }

    /** 角色图片独占索引，角色背景开关与通用继承开关分别控制图片来源。 */
    @Test
    fun characterBackgroundPriorityAndDeletionPreserveSharedFiles() = runBlocking {
        val gson = Gson()
        val characters = CharacterRepository(
            mAppDatabase = mDatabase,
            mMemory = MemoryRepository(mDatabase),
            mGson = gson,
            mRegexCodec = RegexScriptCodec(gson),
            mImages = MessageImageRepository(
                mDatabase = mDatabase,
                mFiles = mFiles,
            ),
        )
        val character = CharacterCardMapper(gson).parseCharacter("""{"name":"Lyra"}""").character
        val common = mFiles.prepareStream(
            "general",
            ByteArrayInputStream("shared".toByteArray()),
            "image/png"
        )
        val portrait = mFiles.prepareStream(
            "character",
            ByteArrayInputStream("shared".toByteArray()),
            "image/png"
        )
        val chat =
            mFiles.prepareStream("chat", ByteArrayInputStream("chat".toByteArray()), "image/png")
        mBackgrounds.save(PageBackground(page = BackgroundPage.General, opacity = 0.3f), common)
        mBackgrounds.save(
            PageBackground(page = BackgroundPage.Chat, useCharacterBackground = true),
            chat
        )
        val id = characters.saveCharacterWithAppearance(
            character = character,
            llmProviderId = 0,
            backgroundUuid = null,
            prepared = portrait,
        )
        assertEquals(portrait.file.uuid, mBackgrounds.observeChat(id).first().fileUuid)
        assertEquals(0.3f, mBackgrounds.observeChat(id).first().bubbleOpacity)
        // 角色内容页只替换图片，完整保留通用页面的透明度和其他参数。
        val general = mBackgrounds.observe(BackgroundPage.General).first()
        assertEquals(
            general.copy(fileUuid = portrait.file.uuid),
            mBackgrounds.observeCharacterContent(id).first(),
        )
        // 禁用角色背景后使用对话图片；关闭跟随并清图后不再回退通用图片。
        val raw = mBackgrounds.observe(BackgroundPage.Chat).first()
        mBackgrounds.save(value = raw.copy(useCharacterBackground = false), prepared = null)
        assertEquals(chat.file.uuid, mBackgrounds.observeChat(id).first().fileUuid)
        assertEquals(general, mBackgrounds.observeCharacterContent(id).first())
        mBackgrounds.save(
            value = raw.copy(
                fileUuid = null,
                useCharacterBackground = false,
                followGeneral = false
            ),
            prepared = null,
        )
        assertNull(mBackgrounds.observeChat(id).first().fileUuid)
        assertEquals(1f, mBackgrounds.observeChat(id).first().bubbleOpacity)
        mBackgrounds.save(value = raw.copy(fileUuid = null), prepared = null)
        assertEquals(portrait.file.uuid, mBackgrounds.observeChat(id).first().fileUuid)
        assertEquals(
            general.copy(fileUuid = portrait.file.uuid),
            mBackgrounds.observeCharacterContent(id).first(),
        )
        characters.deleteCharactersWithSessions(
            listOf(id),
            chatsConfirmed = true,
            lorebookId = null
        )
        assertNull(mFiles.getFileEntity(portrait.file.uuid))
        assertEquals(common.file.uuid, mBackgrounds.observeChat(id).first().fileUuid)
        assertEquals(general, mBackgrounds.observeCharacterContent(id).first())
        mFiles.withFileLease(common.file.uuid) { file -> assertEquals("shared", file.readText()) }
    }

    /** 无效模型关联导致角色与图片一起回滚；同一草稿可重试，替换和移除会回收旧索引。 */
    @Test
    fun characterBackgroundRollbackReplacementAndRemovalAreAtomic() = runBlocking {
        val gson = Gson()
        val characters = CharacterRepository(
            mAppDatabase = mDatabase,
            mMemory = MemoryRepository(mDatabase),
            mGson = gson,
            mRegexCodec = RegexScriptCodec(gson),
            mImages = MessageImageRepository(
                mDatabase = mDatabase,
                mFiles = mFiles,
            ),
        )
        val character = CharacterCardMapper(gson).parseCharacter("""{"name":"Lyra"}""").character
        val first = mFiles.prepareStream(
            "character",
            ByteArrayInputStream("first".toByteArray()),
            "image/png"
        )
        val id = characters.saveCharacterWithAppearance(
            character = character,
            llmProviderId = 0,
            backgroundUuid = null,
            prepared = first,
        )
        val saved = requireNotNull(characters.getCharacterById(id))
        val next = mFiles.prepareStream(
            "character",
            ByteArrayInputStream("next".toByteArray()),
            "image/png"
        )
        try {
            val failure = runCatching {
                characters.saveCharacterWithAppearance(
                    character = saved.copy(name = "Changed"),
                    llmProviderId = Long.MAX_VALUE,
                    backgroundUuid = null,
                    prepared = next,
                )
            }
            assertTrue(failure.isFailure)
            assertEquals(saved, characters.getCharacterById(id))
            assertNull(mFiles.getFileEntity(next.file.uuid))
            mFiles.withFileLease(first.file.uuid) { file -> assertEquals("first", file.readText()) }
            // 重试只发布新的独占索引，旧图在成功事务之后才被删除。
            characters.saveCharacterWithAppearance(
                character = saved,
                llmProviderId = 0,
                backgroundUuid = null,
                prepared = next,
            )
            assertNull(mFiles.getFileEntity(first.file.uuid))
            assertEquals(next.file.uuid, characters.getCharacterById(id)?.backgroundFileUuid)
            characters.saveCharacterWithAppearance(
                character = requireNotNull(characters.getCharacterById(id)),
                llmProviderId = 0,
                backgroundUuid = null,
                prepared = null,
            )
            assertNull(characters.getCharacterById(id)?.backgroundFileUuid)
            assertNull(mFiles.getFileEntity(next.file.uuid))
        } finally {
            mFiles.releasePrepared(next)
        }
    }

}
