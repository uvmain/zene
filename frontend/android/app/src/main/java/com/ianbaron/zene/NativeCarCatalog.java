package com.ianbaron.zene;

import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Base64;
import androidx.annotation.WorkerThread;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaSession;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Synchronous catalog operations; invoke on a worker and deliver their result asynchronously. */
@UnstableApi
final class NativeCarCatalog {
    static final String ROOT_ID = "zene-car-root";
    private static final String PREFIX = "zene-car-1:";
    private static final int PAGE = 50;
    private static final int MAX_OFFSET = 1000000;
    private static final int TOP_SONGS = 100;
    private static final int SEARCH_PREVIEW = 5;
    private static final int MAX_RESPONSE = 8 * 1024 * 1024;
    private final NativeStore store;
    private static final Object ALBUM_CACHE_LOCK = new Object();
    private static String albumCacheAccount;
    private static JSONArray albumCache;

    NativeCarCatalog(NativeStore store) { this.store = store; }

    private static final class Context {
        final JSONObject config;
        final String account;
        Context(JSONObject config, String account) { this.config = config; this.account = account; }
    }

    private Context context() throws IOException {
        try {
            JSONObject config = store.config();
            if (config.optString("serverUrl").isEmpty() || config.optString("apiKey").isEmpty())
                throw new IOException("Sign in to browse your library");
            return new Context(config, store.account(config));
        } catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException("Sign in to browse your library"); }
    }

    private void current(Context context) throws IOException {
        if (!context.account.equals(context().account)) throw new IOException("Account changed; retry the request");
    }

    private static String text(String value, int limit, boolean empty) throws IOException {
        if (value == null || (!empty && value.isEmpty()) || value.length() > limit)
            throw new IOException("Invalid catalog identifier or query");
        for (int i = 0; i < value.length(); i++)
            if (Character.isISOControl(value.charAt(i))) throw new IOException("Invalid catalog identifier or query");
        return value;
    }

    private static String safe(String value, int limit, boolean empty) throws IOException {
        text(value, limit, empty);
        if (value.contains("://") || value.indexOf('@') >= 0) throw new IOException("Invalid catalog identifier");
        return value;
    }

    /** Public cover art URL without credentials, or empty if the server or ID cannot provide one. */
    static String artwork(String serverUrl, String artId) {
        Uri server = Uri.parse(serverUrl);
        if (!"https".equalsIgnoreCase(server.getScheme()) || server.getHost() == null || server.getHost().isEmpty()
                || server.getEncodedUserInfo() != null || artId.isEmpty() || artId.length() > 512
                || artId.equals(".") || artId.equals("..") || artId.contains("://") || artId.indexOf('@') >= 0)
            return "";
        return server.buildUpon().clearQuery().fragment(null)
                .appendPath("share").appendPath(artId).appendPath("img").build().toString();
    }

    private static Uri artworkUri(Context c, String artId) {
        String url = artwork(c.config.optString("serverUrl"), artId);
        return url.isEmpty() ? null : Uri.parse(url);
    }

    private static String coverId(String kind, JSONObject object) throws IOException {
        String cover = object.optString("coverArt", "");
        // Numeric playlist IDs do not identify an image.
        return cover.isEmpty() && !kind.equals("playlist") ? itemId(object) : cover;
    }

    private static final class Node {
        final String account, kind, key, song;
        final int offset, index;
        Node(String account, String kind, String key, int offset, int index, String song) {
            this.account = account; this.kind = kind; this.key = key;
            this.offset = offset; this.index = index; this.song = song;
        }
        Node page(int offset) { return new Node(account, kind, key, offset, -1, ""); }
        Node track(int index, String song) { return new Node(account, kind, key, offset, index, song); }
    }

    private static Node node(Context c, String kind, String key, int offset) {
        return new Node(c.account, kind, key, offset, -1, "");
    }

    private static String id(Node n) throws IOException {
        try {
            JSONObject json = new JSONObject().put("a", n.account).put("k", n.kind).put("v", n.key)
                    .put("o", n.offset).put("i", n.index).put("s", n.song);
            return PREFIX + Base64.encodeToString(json.toString().getBytes(StandardCharsets.UTF_8),
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        } catch (Exception e) { throw new IOException("Cannot create catalog identifier"); }
    }

    private static Node parse(String id, Context c) throws IOException {
        try {
            if (id == null || !id.startsWith(PREFIX) || id.length() > 4096) throw new IOException("Invalid catalog identifier");
            JSONObject json = new JSONObject(new String(Base64.decode(id.substring(PREFIX.length()),
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING), StandardCharsets.UTF_8));
            if (json.length() != 6 || !(json.get("a") instanceof String) || !(json.get("k") instanceof String)
                    || !(json.get("v") instanceof String) || !(json.get("s") instanceof String)
                    || !(json.get("o") instanceof Integer) || !(json.get("i") instanceof Integer))
                throw new IOException("Invalid catalog identifier");
            String kind = json.getString("k");
            String key = json.getString("v");
            // Search keys are user text rather than server identifiers.
            if (kind.startsWith("search-") || (kind.equals("songs") && !key.isEmpty())) text(key, 512, false);
            else safe(key, 512, true);
            Node n = new Node(json.getString("a"), kind, key,
                    json.getInt("o"), json.getInt("i"), safe(json.getString("s"), 512, true));
            if (!n.account.equals(c.account)) throw new IOException("Account changed; refresh the catalog");
            boolean keyed = n.kind.equals("album") || n.kind.equals("artist") || n.kind.equals("playlist");
            boolean search = n.kind.equals("songs") || n.kind.equals("search-albums") || n.kind.equals("search-artists");
            boolean category = n.kind.equals("albums") || n.kind.equals("artists") || n.kind.equals("playlists");
            boolean albumLetter = n.kind.equals("album-letter");
            boolean random = n.kind.equals("random") && n.key.isEmpty() && n.offset == 0 && n.index == -1;
            if ((!keyed && !search && !category && !albumLetter && !random)
                    || (keyed && n.key.isEmpty()) || (category && !n.key.isEmpty())
                    || (albumLetter && (!n.key.matches("[A-Z#]") || n.offset != 0))
                    || (n.offset < 0 || n.offset > MAX_OFFSET || n.offset % PAGE != 0)
                    || n.index < -1 || n.index >= PAGE || (n.index == -1) != n.song.isEmpty()
                    || (n.index >= 0 && !(n.kind.equals("album") || n.kind.equals("playlist") || n.kind.equals("songs")))
                    || !id(n).equals(id)) throw new IOException("Invalid catalog identifier");
            return n;
        } catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException("Invalid catalog identifier"); }
    }

    private JSONObject request(Context c, String endpoint, String... params) throws IOException {
        current(c);
        String requestId = "";
        for (int i = 0; i < params.length; i += 2)
            if ("id".equals(params[i])) requestId = params[i + 1];
        StringBuilder body = new StringBuilder(NativeBackend.form(c.config, requestId));
        for (int i = 0; i < params.length; i += 2)
            if (!"id".equals(params[i]))
                body.append('&').append(params[i]).append('=').append(Uri.encode(params[i + 1]));
        HttpURLConnection conn = null;
        try {
            conn = NativeBackend.request(c.config.getString("serverUrl") + "/rest/" + endpoint,
                    "application/x-www-form-urlencoded", body.toString().getBytes(StandardCharsets.UTF_8));
            JSONObject response = new JSONObject(NativeBackend.read(conn.getInputStream(), MAX_RESPONSE))
                    .getJSONObject("subsonic-response");
            current(c);
            if (!"ok".equals(response.optString("status"))) {
                JSONObject error = response.optJSONObject("error");
                throw new IOException("Library server rejected " + endpoint + (error == null ? "" : " (code " + error.optInt("code") + ")"));
            }
            return response;
        } catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException("Invalid response from library server (" + endpoint + ")"); }
        finally { if (conn != null) conn.disconnect(); }
    }

    private static JSONArray array(JSONObject response, String container, String field) throws IOException {
        JSONObject object = response.optJSONObject(container);
        if (object == null) throw new IOException("Missing " + container + " in server response");
        if (!object.has(field) || object.isNull(field)) return new JSONArray();
        JSONArray a = object.optJSONArray(field);
        if (a == null) throw new IOException("Invalid " + field + " in server response");
        return a;
    }

    private JSONArray albumCache(Context c) throws IOException {
        synchronized (ALBUM_CACHE_LOCK) {
            if (albumCache != null && c.account.equals(albumCacheAccount)) return albumCache;
            JSONArray all = new JSONArray();
            int offset = 0;
            while (true) {
                JSONArray page = array(request(c, "getAlbumList2", "type", "alphabeticalByName",
                        "size", "500", "offset", Integer.toString(offset)), "albumList2", "album");
                for (int i = 0; i < page.length(); i++) all.put(object(page, i));
                if (page.length() < 500) break;
                offset += page.length();
            }
            albumCacheAccount = c.account;
            albumCache = all;
            return albumCache;
        }
    }

    private static String albumLetter(JSONObject album) {
        String name = album.optString("name", album.optString("title"));
        if (name.isEmpty()) return "#";
        String folded = Normalizer.normalize(name, Normalizer.Form.NFD)
                .replaceAll("\\p{Mn}+", "");
        if (folded.isEmpty()) return "#";
        char first = folded.charAt(0);
        if (first >= 'a' && first <= 'z') return Character.toString(Character.toUpperCase(first));
        if (first >= 'A' && first <= 'Z') return Character.toString(first);
        return "#";
    }

    private static LinkedHashMap<String, JSONArray> albumLetters(JSONArray albums) throws IOException {
        LinkedHashMap<String, JSONArray> grouped = new LinkedHashMap<>();
        for (int i = 0; i < albums.length(); i++) {
            JSONObject album = object(albums, i);
            String letter = albumLetter(album);
            if (!grouped.containsKey(letter)) grouped.put(letter, new JSONArray());
            grouped.get(letter).put(album);
        }
        LinkedHashMap<String, JSONArray> ordered = new LinkedHashMap<>();
        if (grouped.containsKey("#")) ordered.put("#", grouped.get("#"));
        for (char letter = 'A'; letter <= 'Z'; letter++) {
            String key = Character.toString(letter);
            if (grouped.containsKey(key)) ordered.put(key, grouped.get(key));
        }
        return ordered;
    }

    private JSONArray albumLetterAlbums(Context c, String letter) throws IOException {
        LinkedHashMap<String, JSONArray> grouped = albumLetters(albumCache(c));
        return grouped.containsKey(letter) ? grouped.get(letter) : new JSONArray();
    }

    private JSONArray entries(Context c, Node n) throws IOException {
        String offset = Integer.toString(n.offset);
        switch (n.kind) {
            case "albums": return albumCache(c);
            case "album-letter": return albumLetterAlbums(c, n.key);
            case "artists": return array(request(c, "getArtistList", "type", "alphabetical", "size", "51", "offset", offset), "artistList", "artist");
            case "playlists": return array(request(c, "getPlaylists"), "playlists", "playlist");
            case "album": return array(request(c, "getAlbum", "id", n.key), "album", "song");
            case "artist": return array(request(c, "getArtist", "id", n.key), "artist", "album");
            case "playlist": return array(request(c, "getPlaylist", "id", n.key), "playlist", "entry");
            case "songs": case "search-albums": case "search-artists":
                String field = n.kind.equals("songs") ? "song" : n.kind.equals("search-albums") ? "album" : "artist";
                return array(request(c, "search3", "query", n.key,
                        "songCount", field.equals("song") ? "51" : "0", "songOffset", offset,
                        "albumCount", field.equals("album") ? "51" : "0", "albumOffset", offset,
                        "artistCount", field.equals("artist") ? "51" : "0", "artistOffset", offset), "searchResult3", field);
            default: throw new IOException("Unsupported catalog item");
        }
    }

    private static boolean serverPaged(Node n) {
        return n.kind.equals("artists") || n.kind.equals("songs") || n.kind.startsWith("search-");
    }

    private static JSONObject object(JSONArray array, int index) throws IOException {
        JSONObject object = array.optJSONObject(index);
        if (object == null) throw new IOException("Invalid library item");
        return object;
    }

    private static String itemId(JSONObject object) throws IOException {
        String value = object.optString("musicBrainzId", "");
        if (value.isEmpty()) value = object.optString("id", "");
        return safe(value, 512, false);
    }

    private static MediaItem folder(Node node, String title, boolean playable, Uri art) throws IOException {
        MediaMetadata metadata = new MediaMetadata.Builder().setTitle(title).setIsBrowsable(true)
                .setIsPlayable(playable).setArtworkUri(art).build();
        return new MediaItem.Builder().setMediaId(id(node)).setMediaMetadata(metadata).build();
    }

    private static MediaItem folder(Node node, String title, String artist, boolean playable, Uri art) throws IOException {
        MediaMetadata.Builder metadata = new MediaMetadata.Builder().setTitle(title).setIsBrowsable(true)
                .setIsPlayable(playable).setArtworkUri(art);
        if (!artist.isEmpty()) metadata.setArtist(artist);
        return new MediaItem.Builder().setMediaId(id(node)).setMediaMetadata(metadata.build()).build();
    }

    private static String albumArtist(JSONObject album) {
        for (String field : new String[] {"displayArtist", "artist"}) {
            Object value = album.opt(field);
            if (value instanceof String) {
                String artist = ((String) value).trim();
                if (!artist.isEmpty()) return artist;
            }
        }
        Object albumArtists = album.opt("albumArtists");
        if (albumArtists instanceof JSONArray) {
            JSONArray artists = (JSONArray) albumArtists;
            ArrayList<String> names = new ArrayList<>();
            for (int i = 0; i < artists.length(); i++) {
                Object entry = artists.opt(i);
                String name = "";
                if (entry instanceof JSONObject) name = ((JSONObject) entry).optString("name", "").trim();
                else if (entry instanceof String) name = ((String) entry).trim();
                if (!name.isEmpty()) names.add(name);
            }
            if (!names.isEmpty()) return String.join(", ", names);
        } else if (albumArtists instanceof JSONObject) {
            String artist = ((JSONObject) albumArtists).optString("name", "").trim();
            if (!artist.isEmpty()) return artist;
        } else if (albumArtists instanceof String) {
            String artist = ((String) albumArtists).trim();
            if (!artist.isEmpty()) return artist;
        }
        return "";
    }

    private static MediaItem song(Context c, Node parent, int index, JSONObject track) throws IOException {
        MediaMetadata metadata = new MediaMetadata.Builder().setTitle(track.optString("title"))
                .setArtist(track.optString("artist")).setAlbumTitle(track.optString("album"))
                .setArtworkUri(artworkUri(c, itemId(track)))
                .setIsBrowsable(false).setIsPlayable(true).build();
        return new MediaItem.Builder().setMediaId(id(parent.track(index, itemId(track))))
                .setMediaMetadata(metadata).build();
    }

    @WorkerThread List<MediaItem> browse(String parentId) throws IOException {
        Context c = context();
        ArrayList<MediaItem> result = new ArrayList<>();
        if (ROOT_ID.equals(parentId)) {
            result.add(folder(node(c, "albums", "", 0), "Albums", false, null));
            result.add(folder(node(c, "artists", "", 0), "Artists", false, null));
            result.add(folder(node(c, "songs", "", 0), "Tracks", false, null));
            result.add(folder(node(c, "playlists", "", 0), "Playlists", false, null));
        } else {
            Node n = parse(parentId, c);
            if (n.index != -1) throw new IOException("Track has no children");
            result.addAll(children(c, n));
        }
        current(c);
        return result;
    }

    @WorkerThread MediaItem getItem(String mediaId) throws IOException {
        Context c = context();
        MediaItem result;
        if (ROOT_ID.equals(mediaId)) {
            result = new MediaItem.Builder().setMediaId(ROOT_ID)
                    .setMediaMetadata(new MediaMetadata.Builder().setTitle("Library")
                            .setIsBrowsable(true).setIsPlayable(false).build()).build();
        } else {
            Node n = parse(mediaId, c);
            if (n.index >= 0) {
                JSONArray items = entries(c, n);
                int position = serverPaged(n) ? n.index : n.offset + n.index;
                JSONObject track = object(items, position);
                if (!n.song.equals(itemId(track))) throw new IOException("Track list changed; browse again");
                result = song(c, n, n.index, track);
            } else if (n.kind.equals("random")) {
                result = randomItem(c);
            } else if (n.offset > 0) {
                result = folder(n, "Next", false, null);
            } else {
                String title;
                String artist = "";
                boolean playable = false;
                Uri art = null;
                switch (n.kind) {
                    case "albums": title = "Albums"; break;
                    case "album-letter": title = n.key; break;
                    case "artists": title = "Artists"; break;
                    case "songs": title = n.key.isEmpty() ? "Tracks" : moreTitle(n.kind); break;
                    case "playlists": title = "Playlists"; break;
                    case "search-albums": case "search-artists": title = moreTitle(n.kind); break;
                    case "album": case "artist": case "playlist":
                        JSONObject object = request(c, n.kind.equals("album") ? "getAlbum"
                                : n.kind.equals("artist") ? "getArtist" : "getPlaylist", "id", n.key)
                                .optJSONObject(n.kind);
                        if (object == null) throw new IOException("Missing " + n.kind + " in server response");
                        title = object.optString("name", object.optString("title"));
                        if (n.kind.equals("album")) artist = albumArtist(object);
                        playable = true;
                        art = artworkUri(c, coverId(n.kind, object));
                        break;
                    default: throw new IOException("Unsupported catalog item");
                }
                result = n.kind.equals("album") ? folder(n, title, artist, playable, art)
                        : folder(n, title, playable, art);
            }
        }
        current(c);
        return result;
    }

    private List<MediaItem> children(Context c, Node n) throws IOException {
        JSONArray items = entries(c, n);
        if (n.kind.equals("albums")) {
            ArrayList<MediaItem> letters = new ArrayList<>();
            for (String letter : albumLetters(items).keySet())
                letters.add(folder(node(c, "album-letter", letter, 0), letter, false, null));
            return letters;
        }
        if (n.kind.equals("album-letter")) {
            ArrayList<MediaItem> albums = new ArrayList<>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = object(items, i);
                String name = item.optString("name", item.optString("title"));
                albums.add(folder(node(c, "album", itemId(item), 0), name, albumArtist(item), true,
                        artworkUri(c, coverId("album", item))));
            }
            return albums;
        }
        int start = serverPaged(n) ? 0 : n.offset;
        int end = Math.min(items.length(), start + PAGE);
        ArrayList<MediaItem> result = new ArrayList<>();
        if (n.kind.equals("songs") && n.key.isEmpty() && n.offset == 0) result.add(randomItem(c));
        for (int i = start; i < end; i++) {
            JSONObject item = object(items, i);
            switch (n.kind) {
                case "album": case "playlist": case "songs": result.add(song(c, n, i - start, item)); break;
                default:
                    String kind = n.kind.equals("artists") || n.kind.equals("search-artists") ? "artist"
                            : n.kind.equals("playlists") ? "playlist" : "album";
                    String name = item.optString("name", item.optString("title"));
                    if (kind.equals("album"))
                        result.add(folder(node(c, kind, itemId(item), 0), name, albumArtist(item), true,
                                artworkUri(c, coverId(kind, item))));
                    else
                        result.add(folder(node(c, kind, itemId(item), 0), name, true,
                                artworkUri(c, coverId(kind, item))));
            }
        }
        if (items.length() > end && n.offset <= MAX_OFFSET - PAGE)
            result.add(folder(n.page(n.offset + PAGE), "Next", false, null));
        return result;
    }

    private static MediaItem randomItem(Context c) throws IOException {
        MediaMetadata metadata = new MediaMetadata.Builder().setTitle("Play random")
                .setIsBrowsable(false).setIsPlayable(true).build();
        return new MediaItem.Builder().setMediaId(id(node(c, "random", "", 0))).setMediaMetadata(metadata).build();
    }

    /** The same random selection as the web player's lucky dip. */
    @WorkerThread MediaSession.MediaItemsWithStartPosition random() throws IOException {
        Context c = context();
        return resolve(c, node(c, "random", "", 0));
    }

    private static String moreTitle(String kind) {
        return kind.equals("songs") ? "More songs" : kind.equals("search-albums") ? "More albums" : "More artists";
    }

    @WorkerThread List<MediaItem> search(String query) throws IOException {
        String q = text(query == null ? "" : query.trim(), 512, false);
        Context c = context();
        ArrayList<MediaItem> result = new ArrayList<>();
        List<List<MediaItem>> previews = new ArrayList<>();
        List<MediaItem> more = new ArrayList<>();
        for (String kind : new String[] {"songs", "search-albums", "search-artists"}) {
            Node category = node(c, kind, q, 0);
            List<MediaItem> matches = children(c, category);
            previews.add(matches.subList(0, Math.min(SEARCH_PREVIEW, matches.size())));
            if (matches.size() > SEARCH_PREVIEW) more.add(folder(category, moreTitle(kind), false, null));
        }
        // Interleave types so that each stays visible when a car host truncates the list.
        for (int i = 0; i < SEARCH_PREVIEW; i++)
            for (List<MediaItem> preview : previews)
                if (i < preview.size()) result.add(preview.get(i));
        result.addAll(more);
        current(c);
        return result;
    }

    static JSONObject nativeSong(String serverUrl, JSONObject source) throws IOException {
        try {
            // Avoid copying server-supplied paths, URLs or credentials into the queue.
            JSONObject track = new JSONObject();
            for (String key : new String[] {"id", "parent", "isDir", "title", "album", "artist", "track", "year", "genre", "coverArt", "size", "duration", "bitRate", "samplingRate", "channelCount", "discNumber", "created", "albumId", "artistId", "musicBrainzId", "starred", "userRating", "averageRating", "genres", "artists", "displayArtist", "albumArtists", "displayAlbumArtist", "playCount"})
                if (source.has(key)) track.put(key, source.get(key));
            String songId = itemId(source);
            track.put("musicBrainzId", songId);
            if (!track.has("id")) track.put("id", songId);
            return new JSONObject().put("id", songId).put("type", "song")
                    .put("title", track.optString("title")).put("artist", track.optString("artist"))
                    .put("album", track.optString("album")).put("artwork", artwork(serverUrl, songId))
                    .put("duration", track.optDouble("duration", 0))
                    .put("data", new JSONObject().put("track", track).toString());
        } catch (Exception e) { throw new IOException("Invalid track metadata"); }
    }

    private List<MediaItem> queue(Context c, Node n) throws IOException {
        JSONArray songs = entries(c, n);
        int end = serverPaged(n) ? Math.min(PAGE, songs.length()) : songs.length();
        return tracks(c, songs, end);
    }

    private List<MediaItem> tracks(Context c, JSONArray songs, int end) throws IOException {
        ArrayList<MediaItem> queue = new ArrayList<>();
        for (int i = 0; i < end; i++) {
            try { queue.add(ZenePlaybackService.item(nativeSong(c.config.optString("serverUrl"), object(songs, i)))); }
            catch (IOException e) { throw e; }
            catch (Exception e) { throw new IOException("Invalid track metadata"); }
        }
        return queue;
    }

    private MediaSession.MediaItemsWithStartPosition resolve(Context c, Node n) throws IOException {
        List<MediaItem> tracks;
        int index = 0;
        if (n.kind.equals("random")) {
            int size = Math.max(1, Math.min(c.config.optInt("luckyDipCount", 200), 1000));
            JSONArray songs = array(request(c, "getRandomSongs", "size", Integer.toString(size)),
                    "randomSongs", "song");
            tracks = tracks(c, songs, songs.length());
        } else if (n.kind.equals("artist")) {
            JSONArray top = array(request(c, "getTopSongs", "id", n.key, "count", Integer.toString(TOP_SONGS)),
                    "topSongs", "song");
            tracks = tracks(c, top, Math.min(TOP_SONGS, top.length()));
        } else if (n.kind.equals("album") || n.kind.equals("playlist") || n.kind.equals("songs")) {
            tracks = queue(c, n);
            if (n.index >= 0) {
                index = serverPaged(n) ? n.index : n.offset + n.index;
                if (index >= tracks.size() || !n.song.equals(tracks.get(index).mediaId))
                    throw new IOException("Track list changed; browse again");
            }
        } else throw new IOException("This catalog item cannot be played");
        if (tracks.isEmpty()) throw new IOException("No playable tracks found");
        current(c);
        return new MediaSession.MediaItemsWithStartPosition(tracks, index, C.TIME_UNSET);
    }

    @WorkerThread MediaSession.MediaItemsWithStartPosition resolve(List<MediaItem> requests) throws IOException {
        if (requests == null || requests.size() != 1 || requests.get(0) == null)
            throw new IOException("Select one catalog item or search query");
        Context c = context();
        MediaItem request = requests.get(0);
        String query = request.requestMetadata.searchQuery;
        if (query != null) {
            String q = text(query.trim(), 512, true);
            Bundle extras = request.requestMetadata.extras;
            if (extras != null) {
                String focus = extras.getString(MediaStore.EXTRA_MEDIA_FOCUS, "");
                String kind = MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE.equals(focus) ? "artist"
                        : MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE.equals(focus) ? "album" : "";
                String name = kind.equals("artist") ? extras.getString(MediaStore.EXTRA_MEDIA_ARTIST, "")
                        : kind.equals("album") ? extras.getString(MediaStore.EXTRA_MEDIA_ALBUM, "") : "";
                if (!name.trim().isEmpty()) {
                    JSONArray matches = entries(c, node(c, kind.equals("artist") ? "search-artists"
                            : "search-albums", text(name.trim(), 512, false), 0));
                    if (matches.length() > 0) return resolve(c, node(c, kind, itemId(object(matches, 0)), 0));
                }
            }
            Node songs = node(c, "songs", q, 0);
            JSONArray found = entries(c, songs);
            if (found.length() > 0) return resolve(c, songs);
            for (String kind : new String[] {"search-albums", "search-artists"}) {
                JSONArray matches = entries(c, node(c, kind, q, 0));
                if (matches.length() > 0)
                    return resolve(c, node(c, kind.equals("search-albums") ? "album" : "artist", itemId(object(matches, 0)), 0));
            }
            current(c);
            throw new IOException("No matching tracks, albums or artists");
        }
        return resolve(c, parse(request.mediaId, c));
    }
}
