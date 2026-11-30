import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

public class Main {
    static String token = System.getenv("GENIUS_ACCESS_TOKEN");
    static String geminiKey = System.getenv("GEMINI_API_KEY");
    static HttpClient client = HttpClient.newHttpClient();

    public static void main(String[] args) throws Exception {
        String artist = "Lil Uzi Vert";
        String search = "mentions cooking dope";

        int artistId = findArtistId(artist);
        if (artistId == -1) {
            System.out.println("Artist not found.");
            return;
        }

        ArrayList<Song> songs = getTopSongs(artistId, 20);

        // Test: ask the AI about the most popular song
        Song first = songs.get(0);
        String lyrics = getLyrics(first);
        if (lyrics.isEmpty()) {
            System.out.println("No lyrics found.");
            return;
        }

        System.out.println("Song: " + first.getTitle());
        System.out.println("Search: " + search);
        System.out.println("AI says: " + askAI(lyrics, search));
    }

    // Sends a request to Genius and returns the JSON text
    static String get(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        return response.body();
    }

    // Searches the artist's name and returns their Genius ID (-1 if not found)
    static int findArtistId(String artist) throws Exception {
        String json = get("https://api.genius.com/search?q="
                + URLEncoder.encode(artist, StandardCharsets.UTF_8));

        JsonArray hits = JsonParser.parseString(json).getAsJsonObject()
                .getAsJsonObject("response")
                .getAsJsonArray("hits");

        for (JsonElement hit : hits) {
            JsonObject primaryArtist = hit.getAsJsonObject()
                    .getAsJsonObject("result")
                    .getAsJsonObject("primary_artist");
            if (primaryArtist.get("name").getAsString().equalsIgnoreCase(artist)) {
                return primaryArtist.get("id").getAsInt();
            }
        }
        return -1;
    }

    // Gets the artist's songs, most popular first, as Song objects
    static ArrayList<Song> getTopSongs(int artistId, int count) throws Exception {
        String json = get("https://api.genius.com/artists/" + artistId
                + "/songs?sort=popularity&per_page=" + count);

        JsonArray songList = JsonParser.parseString(json).getAsJsonObject()
                .getAsJsonObject("response")
                .getAsJsonArray("songs");

        ArrayList<Song> songs = new ArrayList<>();
        int rank = 1;
        for (JsonElement element : songList) {
            JsonObject s = element.getAsJsonObject();
            String title = s.get("title").getAsString();
            String mainArtist = s.getAsJsonObject("primary_artist").get("name").getAsString();
            String url = s.get("url").getAsString();
            songs.add(new Song(title, mainArtist, url, rank));
            rank++;
        }
        return songs;
    }

    // Asks LRCLIB for a song's lyrics (returns "" if none found)
    static String getLyrics(Song song) throws Exception {
        // Remove things like "(Ft. Future)" from the title so LRCLIB can match it
        String title = song.getTitle().replaceAll("\\s*\\(.*?\\)", "").trim();

        String url = "https://lrclib.net/api/search?track_name="
                + URLEncoder.encode(title, StandardCharsets.UTF_8)
                + "&artist_name=" + URLEncoder.encode(song.getArtist(), StandardCharsets.UTF_8);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("User-Agent", "Lyric-Finder (github.com/HakerLouis/Lyric-Finder)")
                .GET()
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        // LRCLIB returns a list of matches; use the first one that has lyrics
        JsonArray results = JsonParser.parseString(response.body()).getAsJsonArray();
        for (JsonElement result : results) {
            JsonObject r = result.getAsJsonObject();
            if (r.has("plainLyrics") && !r.get("plainLyrics").isJsonNull()) {
                return r.get("plainLyrics").getAsString();
            }
        }
        return "";
    }

    // Asks Gemini if the lyrics match the search. Returns "YES: <line>" or "NO"
    static String askAI(String lyrics, String search) throws Exception {
        String prompt = "Here are song lyrics:\n\n" + lyrics
                + "\n\nDoes this song match this search: \"" + search + "\"?"
                + "\nReply with ONLY one of these formats:"
                + "\nYES: <the single best matching line from the lyrics>"
                + "\nNO";

        // Build the JSON body Gemini expects: {"contents":[{"parts":[{"text": prompt}]}]}
        JsonObject part = new JsonObject();
        part.addProperty("text", prompt);
        JsonArray parts = new JsonArray();
        parts.add(part);
        JsonObject content = new JsonObject();
        content.add("parts", parts);
        JsonArray contents = new JsonArray();
        contents.add(content);
        JsonObject body = new JsonObject();
        body.add("contents", contents);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash:generateContent"))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", geminiKey)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        // Dig out the AI's answer: candidates[0].content.parts[0].text
        JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
        if (!json.has("candidates")) {
            return "ERROR: " + response.body();
        }
        return json.getAsJsonArray("candidates").get(0).getAsJsonObject()
                .getAsJsonObject("content")
                .getAsJsonArray("parts").get(0).getAsJsonObject()
                .get("text").getAsString().trim();
    }
}