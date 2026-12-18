package com.tempobox.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.tempobox.model.Corner
import com.tempobox.model.CornerAction
import com.tempobox.model.DrawerItem
import com.tempobox.model.LibraryTab
import com.tempobox.model.MediaButton
import com.tempobox.model.MediaButtonAction
import com.tempobox.model.RowButtonAction
import com.tempobox.model.SwipeAction
import com.tempobox.model.ThemeConfig
import com.tempobox.model.ViewLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class DataStoreSettingsRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)

    /**
     * DataStore keeps worker coroutines alive for the lifetime of the scope it
     * is given. Handing it the TestScope would make runTest fail with
     * UncompletedCoroutinesError (it waits for all children to finish), so the
     * store gets its own Job-rooted scope on the same test dispatcher —
     * cancelled in tearDown.
     */
    private val storeScope = CoroutineScope(dispatcher + Job())
    private lateinit var file: File
    private lateinit var repository: DataStoreSettingsRepository

    private lateinit var dataStore: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>

    @Before
    fun setUp() {
        file = File(tmp.root, "settings.preferences_pb")
        dataStore = PreferenceDataStoreFactory.create(scope = storeScope) { file }
        repository = DataStoreSettingsRepository(dataStore)
    }

    /** Plants a raw string under a group key, simulating on-disk state. */
    private suspend fun plantRaw(key: String, raw: String) {
        dataStore.edit { prefs ->
            prefs[androidx.datastore.preferences.core.stringPreferencesKey(key)] = raw
        }
    }

    @After
    fun tearDown() {
        storeScope.cancel()
    }

    @Test
    fun `fresh store yields product defaults`() = scope.runTest {
        val settings = repository.settings.first()
        assertThat(settings.library.autoRescanAndWatch).isTrue() // spec: default ON
        assertThat(settings.ui.swipeLeft).isEqualTo(SwipeAction.ADD_TO_QUEUE)
        assertThat(settings.ui.drawerItems).isEqualTo(UiSettings.DEFAULT_DRAWER_ITEMS)
        assertThat(settings.ui.artistLayout).isEqualTo(ViewLayout.CARD)
        assertThat(settings.ui.genreLayout).isEqualTo(ViewLayout.LIST) // tab was list-only pre-toggle
        assertThat(settings.ui.rowButton).isEqualTo(RowButtonAction.PLAY) // the button's original behavior
        assertThat(settings.shuffle.antiRepeat).isTrue() // spec: default ON
        assertThat(settings.shuffle.ratingBias).isFalse()
        assertThat(settings.queue.persistQueue).isTrue()
        assertThat(settings.scrobble.broadcastScrobbles).isTrue() // spec: default ON
    }

    @Test
    fun `updates persist and other groups stay untouched`() = scope.runTest {
        repository.updateLibrary { it.copy(locations = listOf("/storage/emulated/0/Music")) }
        repository.updateShuffle { it.copy(ratingBias = true) }

        val settings = repository.settings.first()
        assertThat(settings.library.locations).containsExactly("/storage/emulated/0/Music")
        assertThat(settings.shuffle.ratingBias).isTrue()
        assertThat(settings.ui.swipeRight).isEqualTo(SwipeAction.ADD_TO_PLAYLIST) // untouched default
    }

    @Test
    fun `complex values survive the JSON round trip`() = scope.runTest {
        repository.updateUi {
            it.copy(
                drawerItems = it.drawerItems + DrawerItem.LibraryView(LibraryTab.GENRES, "My genres"),
            )
        }
        repository.updateNowPlaying {
            it.copy(cornerActions = it.cornerActions + (Corner.TOP_LEFT to CornerAction.SET_AS_WALLPAPER))
        }
        repository.updateTheme { it.copy(darkMode = ThemeConfig.DarkMode.DARK, primaryArgb = 0xFF123456) }

        val settings = repository.settings.first()
        assertThat(settings.ui.drawerItems.last())
            .isEqualTo(DrawerItem.LibraryView(LibraryTab.GENRES, "My genres"))
        assertThat(settings.nowPlaying.cornerActions[Corner.TOP_LEFT])
            .isEqualTo(CornerAction.SET_AS_WALLPAPER)
        assertThat(settings.theme.primaryArgb).isEqualTo(0xFF123456)
    }

    @Test
    fun `genre layout round-trips and a stored group without it keeps the default`() = scope.runTest {
        repository.updateUi { it.copy(genreLayout = ViewLayout.CARD) }
        assertThat(repository.settings.first().ui.genreLayout).isEqualTo(ViewLayout.CARD)

        // A UI group persisted before the field existed must decode to LIST.
        plantRaw("ui", """{"artistLayout":"LIST"}""")
        val ui = repository.settings.first().ui
        assertThat(ui.artistLayout).isEqualTo(ViewLayout.LIST)
        assertThat(ui.genreLayout).isEqualTo(ViewLayout.LIST)
    }

    @Test
    fun `row button choice round-trips and a stored group without it keeps Play`() = scope.runTest {
        repository.updateUi { it.copy(rowButton = RowButtonAction.SHUFFLE) }
        assertThat(repository.settings.first().ui.rowButton).isEqualTo(RowButtonAction.SHUFFLE)

        // A UI group persisted before the field existed must decode to PLAY.
        plantRaw("ui", """{"swipeLeft":"SHUFFLE"}""")
        val ui = repository.settings.first().ui
        assertThat(ui.swipeLeft).isEqualTo(SwipeAction.SHUFFLE)
        assertThat(ui.rowButton).isEqualTo(RowButtonAction.PLAY)
    }

    @Test
    fun `sequential transforms compose`() = scope.runTest {
        repository.updateLibrary { it.copy(locations = it.locations + "/a") }
        repository.updateLibrary { it.copy(locations = it.locations + "/b") }
        assertThat(repository.settings.first().library.locations).containsExactly("/a", "/b").inOrder()
    }

    // ------------------------------------------------------------ defensive decoding

    @Test
    fun `corrupt group falls back to its defaults without crashing`() = scope.runTest {
        plantRaw("shuffle", "{definitely not json")

        val settings = repository.settings.first()
        assertThat(settings.shuffle).isEqualTo(ShuffleSettings()) // defaults
        assertThat(settings.shuffle.antiRepeat).isTrue()
    }

    @Test
    fun `one corrupt group does not poison the others`() = scope.runTest {
        repository.updateLibrary { it.copy(locations = listOf("/music")) }
        plantRaw("queue", "[]") // wrong JSON shape for QueueSettings

        val settings = repository.settings.first()
        assertThat(settings.queue).isEqualTo(QueueSettings()) // corrupt → defaults
        assertThat(settings.library.locations).containsExactly("/music") // intact
    }

    @Test
    fun `updating a corrupt group starts from defaults and repairs the stored value`() = scope.runTest {
        plantRaw("shuffle", "{corrupt")
        repository.updateShuffle { it.copy(ratingBias = true) }

        val shuffle = repository.settings.first().shuffle
        assertThat(shuffle.ratingBias).isTrue() // the transform applied
        assertThat(shuffle.antiRepeat).isTrue() // started from defaults, not garbage
    }

    @Test
    fun `updating a corrupt group preserves the raw value instead of destroying it`() = scope.runTest {
        plantRaw("shuffle", "{corrupt")
        repository.updateShuffle { it.copy(ratingBias = true) }

        val key = androidx.datastore.preferences.core.stringPreferencesKey("shuffle.corrupt")
        assertThat(dataStore.data.first()[key]).isEqualTo("{corrupt")
    }

    @Test
    fun `updating a healthy group writes no corrupt copy`() = scope.runTest {
        repository.updateShuffle { it.copy(ratingBias = true) }
        val key = androidx.datastore.preferences.core.stringPreferencesKey("shuffle.corrupt")
        assertThat(dataStore.data.first()[key]).isNull()
    }

    @Test
    fun `a corrupt DataStore file resets to defaults instead of crashing every collector`() = scope.runTest {
        val corruptFile = File(tmp.root, "corrupt.preferences_pb").apply {
            writeText("this is not a preferences protobuf")
        }
        val store = PreferenceDataStoreFactory.create(
            corruptionHandler = DataStoreSettingsRepository.corruptionHandler(),
            scope = storeScope,
        ) { corruptFile }

        val settings = DataStoreSettingsRepository(store).settings.first()
        assertThat(settings.shuffle.antiRepeat).isTrue() // product defaults, no crash
    }

    @Test
    fun `unknown fields from a future schema are tolerated`() = scope.runTest {
        // A newer app version may add fields; an older one must still decode.
        plantRaw("shuffle", """{"antiRepeat":false,"ratingBias":true,"futureFlag":42}""")

        val shuffle = repository.settings.first().shuffle
        assertThat(shuffle.antiRepeat).isFalse()
        assertThat(shuffle.ratingBias).isTrue()
    }

    @Test
    fun `a stored bluetooth group with the removed volume gestures keeps its other values`() = scope.runTest {
        // Written by versions that had triple-tap volume gestures.
        plantRaw(
            "bluetooth",
            """{"startOnConnect":true,"volumeUpTripleTap":"NEXT_TRACK","volumeDownTripleTap":"STOP","buttonRemap":{"NEXT":"PLAY_PAUSE"}}""",
        )

        val bluetooth = repository.settings.first().bluetooth
        assertThat(bluetooth.startOnConnect).isTrue()
        assertThat(bluetooth.buttonRemap).containsExactly(MediaButton.NEXT, MediaButtonAction.PLAY_PAUSE)
    }

    @Test
    fun `missing fields in a stored group fall back to field defaults`() = scope.runTest {
        // A group written before a field existed must decode with the new default.
        plantRaw("library", """{"locations":["/sd/Music"]}""")

        val library = repository.settings.first().library
        assertThat(library.locations).containsExactly("/sd/Music")
        assertThat(library.autoRescanAndWatch).isTrue() // product default kicks in
    }
}
