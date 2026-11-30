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
import java.util.Comparator;
import java.util.Scanner;

public class Main {
    static String token = System.getenv("GENIUS_ACCESS_TOKEN");
    static String geminiKey = System.getenv("GEMINI_API_KEY");
    static HttpClient client = HttpClient.newHttpClient();

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        System.out.println("=== Lyric Finder ===");

        boolean keepGoing = true;
        while (keepGoing) {
            System.out.print("\nArtist: ");
            String artist = scanner.nextLine().trim();

            System.out.print("What are you looking for? (e.g. mentions standing on money): ");
            String search = scanner.nextLine().trim();

            System.out.print("How many top songs to check? (1-50, press Enter for 20): ");
            int count = readCount(scanner.nextLine().trim());

            if (artist.isEmpty() || search.isEmpty()) {
                System.out.println("Artist and search can't be empty.");
            } else {
                runSearch(artist, search, count);
            }

            System.out.print("\nSearch again? (y/n): ");
            keepGoing = scanner.nextLine().trim().equalsIgnoreCase("y");
        }
        System.out.println("Bye!");
    }

    // Turns what the user typed into a song count between 1 and 50 (20 if blank or invalid)
    static int readCount(String input) {
        try {
            int count = Integer.parseInt(input);
            return Math.max(1, Math.min(50, count));
        } catch (NumberFormatException e) {
            return 20;
        }
    }

    // Does one full search: find artist, get songs + lyrics, ask the AI, print ranked matches
    static void runSearch(String artist, String search, int count) throws Exception {
        int artistId = findArtistId(artist);
        if (artistId == -1) {
            System.out.println("Artist not found.");
            return;
        }

        ArrayList<Song> songs = getTopSongs(artistId, count);

        // Get lyrics for every song, keeping only the songs that have lyrics
        ArrayList<Song> songsWithLyrics = new ArrayList<>();
        ArrayList<String> lyricsList = new ArrayList<>();
        ArrayList<String> noLyrics = new ArrayList<>();
        for (Song song : songs) {
            String lyrics = getLyrics(song);
            if (lyrics.isEmpty()) {
                noLyrics.add(song.getTitle());
            } else {
                songsWithLyrics.add(song);
                lyricsList.add(lyrics);
            }
        }

        System.out.println("Checked " + songsWithLyrics.size() + " songs with lyrics.");
        if (!noLyrics.isEmpty()) {
            System.out.println("No lyrics found for: " + String.join(", ", noLyrics));
        }

        if (songsWithLyrics.isEmpty()) {
            System.out.println("Couldn't find lyrics for any of this artist's songs.");
            return;
        }

        // Ask the AI about ALL the songs in one request
        String answer = askAI(buildPrompt(songsWithLyrics, lyricsList, search));
        if (answer.startsWith("ERROR")) {
            System.out.println(answer);
            return;
        }
        System.out.println("AI raw answer:\n" + answer);

        // The AI answers one line per match, like "3: <matching line>"
        ArrayList<Song> matches = new ArrayList<>();
        for (String line : answer.split("\n")) {
            // Remove extra stuff the AI sometimes adds, like "**" or "SONG " before the number
            line = line.replace("*", "").replaceFirst("(?i)^song\\s*", "").trim();
            if (line.matches("\\d+:.*")) {
                int number = Integer.parseInt(line.substring(0, line.indexOf(":")));
                if (number >= 1 && number <= songsWithLyrics.size()) {
                    Song song = songsWithLyrics.get(number - 1);
                    song.setMatchingLine(line.substring(line.indexOf(":") + 1).trim());
                    matches.add(song);
                }
            }
        }

        // Sort matches from most to least popular
        matches.sort(Comparator.comparingInt(Song::getPopularityRank));

        System.out.println("\nFound " + matches.size() + " matching songs (most popular first):");
        for (Song song : matches) {
            System.out.println("#" + song.getPopularityRank() + " " + song.getTitle() + " by " + song.getArtist());
            System.out.println("   \"" + song.getMatchingLine() + "\"");
            System.out.println("   " + song.getUrl());
        }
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

    // Puts every song's lyrics into one numbered prompt for the AI
    static String buildPrompt(ArrayList<Song> songs, ArrayList<String> lyricsList, String search) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("You are checking song lyrics for a search.\n");
        prompt.append("Search: \"").append(search).append("\"\n\n");
        prompt.append("Rules:\n");
        prompt.append("- Only include a song if a line in its lyrics clearly matches the search.\n");
        prompt.append("- Count indirect references too (nicknames, slang, or lines clearly aimed at the subject, like disses).\n");
        prompt.append("- Do NOT guess. If you are not sure a line matches, leave the song out.\n");
        prompt.append("- The line you quote must appear in that song's lyrics and must be the line that matches.\n\n");
        prompt.append("Below are numbered songs with their lyrics.\n\n");
        for (int i = 0; i < songs.size(); i++) {
            prompt.append("=== SONG ").append(i + 1).append(": ").append(songs.get(i).getTitle()).append(" ===\n");
            prompt.append(lyricsList.get(i)).append("\n\n");
        }
        prompt.append("For every song that matches, write one line in exactly this format:\n");
        prompt.append("<song number>: <the matching line from that song's lyrics>\n");
        prompt.append("Only list songs that match. If no songs match, reply with NONE.");
        return prompt.toString();
    }

    // Sends a prompt to Gemini and returns its answer (or "ERROR: ..." if something went wrong)
    static String askAI(String prompt) throws Exception {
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
                .uri(URI.create("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent"))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", geminiKey)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();

        // If we hit the per-minute limit (429), wait and try again
        HttpResponse<String> response = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 429) {
                break;
            }
            System.out.println("Rate limit hit, waiting 20 seconds...");
            Thread.sleep(20000);
        }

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