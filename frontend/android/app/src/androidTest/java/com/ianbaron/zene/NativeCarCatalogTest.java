package com.ianbaron.zene;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.MediaStore;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaSession;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

@UnstableApi
@RunWith(AndroidJUnit4.class)
public class NativeCarCatalogTest {
    private NativeStore store;
    private NativeCarCatalog catalog;
    private ServerSocket server;
    private Thread thread;
    private Context target;
    private String prefsName;
    private volatile String lastBody = "";
    private volatile boolean switchAccount;
    private volatile Throwable serverError;
    private volatile int albumListRequests;
    private volatile boolean manyAlbumLetters;

    @Before public void setup() throws Exception {
        target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        prefsName = "zene_car_catalog_test_" + java.util.UUID.randomUUID();
        Context context = new ContextWrapper(target) {
            @Override public Context getApplicationContext() { return this; }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return super.getSharedPreferences(prefsName, mode);
            }
        };
        store = new NativeStore(context);
        server = new ServerSocket(0);
        store.saveConfig(new JSONObject().put("serverUrl", "http://127.0.0.1:" + server.getLocalPort()).put("apiKey", "test-key"));
        catalog = new NativeCarCatalog(store);
        thread = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket socket = server.accept()) {
                    InputStream in = socket.getInputStream();
                    ByteArrayOutputStream headers = new ByteArrayOutputStream();
                    int b, state = 0;
                    while ((b = in.read()) != -1) {
                        headers.write(b);
                        state = (state == 0 && b == '\r') || (state == 2 && b == '\r') ? state + 1
                                : (state == 1 && b == '\n') || (state == 3 && b == '\n') ? state + 1 : 0;
                        if (state == 4) break;
                    }
                    String header = headers.toString("UTF-8");
                    int length = 0;
                    for (String line : header.split("\r\n"))
                        if (line.toLowerCase(java.util.Locale.US).startsWith("content-length:"))
                            length = Integer.parseInt(line.substring(line.indexOf(':') + 1).trim());
                    ByteArrayOutputStream body = new ByteArrayOutputStream();
                    for (int i = 0; i < length; i++) body.write(in.read());
                    lastBody = body.toString("UTF-8");
                    JSONObject response = new JSONObject().put("status", "ok");
                    if (header.startsWith("POST /rest/getPlaylists ")) {
                        response.put("playlists", new JSONObject().put("playlist", new JSONArray()
                                .put(new JSONObject().put("id", "7").put("name", "Mix"))));
                    } else if (header.startsWith("POST /rest/getAlbumList2 ")) {
                        albumListRequests++;
                        JSONArray albums = new JSONArray()
                                .put(new JSONObject().put("id", "album-1984").put("name", "1984"))
                                .put(new JSONObject().put("id", "album-abra").put("name", "Abracadabra").put("displayArtist", "The Wizards").put("artist", "Wizards"))
                                .put(new JSONObject().put("id", "album-eclipse").put("name", "Eclipse").put("artist", "Echo"))
                                .put(new JSONObject().put("id", "album-accent").put("name", "Éclipse")
                                        .put("albumArtists", new JSONArray().put(new JSONObject().put("name", "Écho"))))
                                .put(new JSONObject().put("id", "album-object").put("name", "Object Album")
                                        .put("albumArtists", new JSONObject().put("name", "Object Artist")))
                                .put(new JSONObject().put("id", "album-string").put("name", "String Album")
                                        .put("albumArtists", "String Artist"))
                                .put(new JSONObject().put("id", "album-uber").put("name", "Über").put("displayArtist", "Rammstein"));
                        if (manyAlbumLetters)
                            for (int i = 0; i < 51; i++)
                                albums.put(new JSONObject().put("id", "many-" + i).put("name", "Album " + i));
                        response.put("albumList2", new JSONObject().put("album", albums));
                    } else if (header.startsWith("POST /rest/getPlaylist ")) {
                        JSONArray tracks = new JSONArray();
                        for (int i = 0; i < 52; i++) tracks.put(track(i == 50 ? "duplicate" : i == 51 ? "duplicate" : "song" + i));
                        response.put("playlist", new JSONObject().put("name", "Mix").put("entry", tracks));
                    } else if (header.startsWith("POST /rest/search3 ")) {
                        if (lastBody.contains("query=many&")) {
                            JSONArray songs = new JSONArray(), albums = new JSONArray(), artists = new JSONArray();
                            for (int i = 0; i < 51; i++) {
                                if (lastBody.contains("songCount=51")) songs.put(track("s" + i));
                                if (lastBody.contains("albumCount=51")) albums.put(new JSONObject().put("id", "al" + i).put("name", "Album " + i));
                                if (lastBody.contains("artistCount=51")) artists.put(new JSONObject().put("id", "ar" + i).put("name", "Artist " + i));
                            }
                            response.put("searchResult3", new JSONObject().put("song", songs)
                                    .put("album", albums).put("artist", artists));
                        } else response.put("searchResult3", new JSONObject().put("song", new JSONArray().put(track("found")))
                                .put("album", new JSONArray()).put("artist", new JSONArray()
                                        .put(new JSONObject().put("id", "artist-1").put("name", "Artist"))));
                    } else if (header.startsWith("POST /rest/getTopSongs ")) {
                        response.put("topSongs", new JSONObject().put("song",
                                new JSONArray().put(track("top1")).put(track("top2"))));
                    } else if (header.startsWith("POST /rest/getRandomSongs ")) {
                        response.put("randomSongs", new JSONObject().put("song",
                                new JSONArray().put(track("random1")).put(track("random2"))));
                    } else throw new IOException("Unexpected request: " + header);
                    if (switchAccount) store.saveConfig(new JSONObject().put("serverUrl", "http://127.0.0.1:" + server.getLocalPort()).put("apiKey", "different"));
                    byte[] data = new JSONObject().put("subsonic-response", response).toString().getBytes(StandardCharsets.UTF_8);
                    OutputStream out = socket.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + data.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                    out.write(data);
                    out.flush();
                } catch (Throwable e) { if (!server.isClosed()) serverError = e; }
            }
        });
        thread.start();
    }

    private static JSONObject track(String id) throws Exception {
        return new JSONObject().put("id", id).put("musicBrainzId", id).put("title", "Title")
                .put("artist", "Artist").put("album", "Album").put("duration", 120).put("path", "/secret/path");
    }

    @After public void cleanup() throws Exception {
        server.close();
        thread.join(5000);
        target.deleteSharedPreferences(prefsName);
        if (serverError != null) throw new AssertionError(serverError);
    }

    @Test public void playlistPagesResolveExactDuplicateAndSendCorrectId() throws Exception {
        List<MediaItem> root = catalog.browse(NativeCarCatalog.ROOT_ID);
        MediaItem playlists = root.get(3);
        MediaItem playlist = catalog.browse(playlists.mediaId).get(0);
        assertEquals("Library", catalog.getItem(NativeCarCatalog.ROOT_ID).mediaMetadata.title);
        assertEquals("Playlists", catalog.getItem(playlists.mediaId).mediaMetadata.title);
        assertEquals("Mix", catalog.getItem(playlist.mediaId).mediaMetadata.title);
        List<MediaItem> first = catalog.browse(playlist.mediaId);
        assertEquals(51, first.size());
        assertTrue(lastBody.contains("&id=7"));
        List<MediaItem> second = catalog.browse(first.get(50).mediaId);
        assertEquals("Next", catalog.getItem(first.get(50).mediaId).mediaMetadata.title);
        assertEquals(second.get(1).mediaId, catalog.getItem(second.get(1).mediaId).mediaId);
        assertEquals(2, second.size());
        assertNotEquals(second.get(0).mediaId, second.get(1).mediaId);
        MediaSession.MediaItemsWithStartPosition result = catalog.resolve(Collections.singletonList(second.get(1)));
        assertEquals(52, result.mediaItems.size());
        assertEquals(51, result.startIndex);
        assertEquals("duplicate", result.mediaItems.get(50).mediaId);
        assertEquals("duplicate", result.mediaItems.get(51).mediaId);
        JSONObject nativeItem = new JSONObject(result.mediaItems.get(51).mediaMetadata.extras.getString("item"));
        JSONObject track = new JSONObject(nativeItem.getString("data")).getJSONObject("track");
        assertEquals("duplicate", track.getString("musicBrainzId"));
        assertFalse(track.has("path"));
    }

    @Test public void albumsBrowseByInitialLetterAndRenderMatchingAlbums() throws Exception {
        MediaItem albums = catalog.browse(NativeCarCatalog.ROOT_ID).get(0);
        List<MediaItem> letters = catalog.browse(albums.mediaId);

        assertEquals(6, letters.size());
        assertEquals("#", letters.get(0).mediaMetadata.title);
        assertEquals("A", letters.get(1).mediaMetadata.title);
        assertEquals("E", letters.get(2).mediaMetadata.title);
        assertEquals("O", letters.get(3).mediaMetadata.title);
        assertEquals("S", letters.get(4).mediaMetadata.title);
        assertEquals("U", letters.get(5).mediaMetadata.title);

        List<MediaItem> aAlbums = catalog.browse(letters.get(1).mediaId);
        assertEquals(1, aAlbums.size());
        assertEquals("Abracadabra", aAlbums.get(0).mediaMetadata.title);
        assertEquals("The Wizards", aAlbums.get(0).mediaMetadata.artist);

        List<MediaItem> eAlbums = catalog.browse(letters.get(2).mediaId);
        assertEquals(2, eAlbums.size());
        assertEquals("Eclipse", eAlbums.get(0).mediaMetadata.title);
        assertEquals("Echo", eAlbums.get(0).mediaMetadata.artist);
        assertEquals("Éclipse", eAlbums.get(1).mediaMetadata.title);
        assertEquals("Écho", eAlbums.get(1).mediaMetadata.artist);

        List<MediaItem> objectAlbums = catalog.browse(letters.get(3).mediaId);
        assertEquals(1, objectAlbums.size());
        assertEquals("Object Artist", objectAlbums.get(0).mediaMetadata.artist);

        List<MediaItem> stringAlbums = catalog.browse(letters.get(4).mediaId);
        assertEquals(1, stringAlbums.size());
        assertEquals("String Artist", stringAlbums.get(0).mediaMetadata.artist);

        List<MediaItem> hashAlbums = catalog.browse(letters.get(0).mediaId);
        assertEquals(1, hashAlbums.size());
        assertEquals("1984", hashAlbums.get(0).mediaMetadata.title);
        assertNull(hashAlbums.get(0).mediaMetadata.artist);
    }

    @Test public void albumLetterCacheIsReusedUntilAccountChanges() throws Exception {
        MediaItem albums = catalog.browse(NativeCarCatalog.ROOT_ID).get(0);
        catalog.browse(albums.mediaId);
        assertEquals(1, albumListRequests);

        catalog.browse(albums.mediaId);
        assertEquals(1, albumListRequests);

        store.saveConfig(store.config().put("apiKey", "different"));
        MediaItem refreshedAlbums = catalog.browse(NativeCarCatalog.ROOT_ID).get(0);
        catalog.browse(refreshedAlbums.mediaId);
        assertEquals(2, albumListRequests);
    }

    @Test public void albumLetterDoesNotPageMatchingAlbums() throws Exception {
        manyAlbumLetters = true;
        MediaItem albums = catalog.browse(NativeCarCatalog.ROOT_ID).get(0);
        List<MediaItem> letters = catalog.browse(albums.mediaId);
        MediaItem aLetter = null;
        for (MediaItem letter : letters)
            if ("A".equals(letter.mediaMetadata.title)) aLetter = letter;
        assertNotNull(aLetter);
        List<MediaItem> matching = catalog.browse(aLetter.mediaId);
        assertEquals(52, matching.size());
        for (MediaItem album : matching)
            assertNotEquals("Next", album.mediaMetadata.title);
    }

    @Test public void searchResolvesAndRejectsStaleAndMalformedIds() throws Exception {
        List<MediaItem> results = catalog.search("hello");
        assertEquals(2, results.size());
        assertEquals("found", catalog.resolve(Collections.singletonList(results.get(0))).mediaItems.get(0).mediaId);
        MediaItem request = new MediaItem.Builder().setRequestMetadata(new MediaItem.RequestMetadata.Builder()
                .setSearchQuery("hello").build()).build();
        assertEquals("found", catalog.resolve(Collections.singletonList(request)).mediaItems.get(0).mediaId);
        try { catalog.browse("zene-car-1:garbage"); fail(); } catch (IOException expected) { }
        switchAccount = true;
        try { catalog.search("hello"); fail(); } catch (IOException expected) { assertTrue(expected.getMessage().contains("Account changed")); }
        try { catalog.resolve(Collections.singletonList(results.get(0))); fail(); } catch (IOException expected) { assertTrue(expected.getMessage().contains("Account changed")); }
    }

    @Test public void playRandomUsesLuckyDipCount() throws Exception {
        assertEquals("random1", catalog.random().mediaItems.get(0).mediaId);
        assertTrue(lastBody.contains("&size=200"));
        store.saveConfig(store.config().put("luckyDipCount", 50));
        MediaItem tracks = catalog.browse(NativeCarCatalog.ROOT_ID).get(2);
        MediaItem entry = catalog.browse(tracks.mediaId).get(0);
        assertEquals("Play random", catalog.getItem(entry.mediaId).mediaMetadata.title);
        assertEquals(2, catalog.resolve(Collections.singletonList(entry)).mediaItems.size());
        assertTrue(lastBody.contains("&size=50"));
    }

    @Test public void artistPlaysTopSongs() throws Exception {
        MediaItem artist = catalog.search("hello").get(1);
        MediaSession.MediaItemsWithStartPosition result = catalog.resolve(Collections.singletonList(artist));
        assertEquals(2, result.mediaItems.size());
        assertEquals("top1", result.mediaItems.get(0).mediaId);
        assertEquals("top2", result.mediaItems.get(1).mediaId);
        assertEquals(0, result.startIndex);
        assertTrue(lastBody.contains("&id=artist-1"));
        assertTrue(lastBody.contains("&count=100"));
    }

    @Test public void searchTextMayContainAddressCharacters() throws Exception {
        MediaItem found = catalog.search("me@host https://x").get(0);
        assertTrue(lastBody.contains("query=me%40host%20https%3A%2F%2Fx"));
        assertEquals("found", catalog.resolve(Collections.singletonList(found)).mediaItems.get(0).mediaId);
    }

    @Test public void emptyVoiceQueryUsesAvailableTracks() throws Exception {
        MediaItem request = new MediaItem.Builder().setRequestMetadata(new MediaItem.RequestMetadata.Builder()
                .setSearchQuery("").build()).build();
        assertEquals("found", catalog.resolve(Collections.singletonList(request)).mediaItems.get(0).mediaId);
    }

    @Test public void voiceArtistFocusPlaysArtistTopSongs() throws Exception {
        Bundle extras = new Bundle();
        extras.putString(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE);
        extras.putString(MediaStore.EXTRA_MEDIA_ARTIST, "Artist");
        MediaItem request = new MediaItem.Builder().setRequestMetadata(new MediaItem.RequestMetadata.Builder()
                .setSearchQuery("hello").setExtras(extras).build()).build();
        assertEquals("top1", catalog.resolve(Collections.singletonList(request)).mediaItems.get(0).mediaId);
    }

    @Test public void artworkIsKeptOnlyAsCredentialFreeHttps() throws Exception {
        String expected = "https://music.example/base/share/a%2Fb/img";
        assertEquals(expected, NativeCarCatalog.artwork("https://music.example/base/?apiKey=secret#x", "a/b"));
        assertEquals("", NativeCarCatalog.artwork("http://music.example", "a"));
        assertEquals("", NativeCarCatalog.artwork("https://user:pass@music.example", "a"));
        assertEquals("", NativeCarCatalog.artwork("https://music.example", ".."));
        JSONObject item = NativeCarCatalog.nativeSong("https://music.example/base", track("a/b"));
        assertEquals(expected, item.getString("artwork"));
        assertEquals(expected, ZenePlaybackService.item(item).mediaMetadata.artworkUri.toString());
    }

    @Test public void searchInterleavesTypesAndKeepsSongQueue() throws Exception {
        List<MediaItem> results = catalog.search("many");
        assertEquals(18, results.size());
        assertEquals("Title", results.get(0).mediaMetadata.title);
        assertEquals("Album 0", results.get(1).mediaMetadata.title);
        assertEquals("Artist 0", results.get(2).mediaMetadata.title);
        MediaSession.MediaItemsWithStartPosition selected =
                catalog.resolve(Collections.singletonList(results.get(3)));
        assertEquals(50, selected.mediaItems.size());
        assertEquals(1, selected.startIndex);
        MediaItem moreSongs = results.get(15);
        assertEquals("More songs", catalog.getItem(moreSongs.mediaId).mediaMetadata.title);
        List<MediaItem> page = catalog.browse(moreSongs.mediaId);
        assertEquals(51, page.size());
        assertEquals("Next", page.get(50).mediaMetadata.title);
    }
}
