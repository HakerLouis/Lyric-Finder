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

    static final int MAX_SONGS = 300;   // most songs the user can ask for
    static final int BATCH_SIZE = 25;   // how many songs to send to the AI at once

    public static void main(String[] args) {
        // Stop right away if the API keys aren't set up
        if (token == null || token.isBlank() || geminiKey == null || geminiKey.isBlank()) {
            System.out.println("Missing API keys. Set GENIUS_ACCESS_TOKEN and GEMINI_API_KEY (see README).");
            return;
        }

        Scanner scanner = new Scanner(System.in);
        System.out.println("=== Lyric Finder ===");

        boolean keepGoing = true;
        while (keepGoing) {
            // 1. Ask for the artist and check it exists BEFORE asking anything else
            String artist = "";
            int artistId = -1;
            while (artistId == -1) {
                System.out.print("\nArtist: ");
                artist = scanner.nextLine().trim();
                if (artist.isEmpty()) {
                    System.out.println("Artist can't be empty.");
                    continue;
                }
                try {
                    artistId = findArtistId(artist);
                } catch (Exception e) {
                    System.out.println("Couldn't reach Genius: " + e.getMessage());
                    continue;
                }
                if (artistId == -1) {
                    System.out.println("Artist not found. Check the spelling and try again (e.g. \"Lil Uzi Vert\").");
                }
            }

            // 2. Ask what they're looking for (can't be empty)
            String search = "";
            while (search.isEmpty()) {
                System.out.print("What are you looking for in the lyrics? ");
                search = scanner.nextLine().trim();
                if (search.isEmpty()) {
                    System.out.println("Search can't be empty.");
                }
            }

            // 3. Ask how many songs to check (must be a real number from 1 to MAX_SONGS)
            int count = askCount(scanner);

            // If anything goes wrong (no internet, bad response), show a message instead of crashing
            try {
                runSearch(artist, artistId, search, count);
            } catch (Exception e) {
                System.out.println("\nSomething went wrong: " + e.getMessage());
            }

            System.out.print("\nSearch again? (y/n): ");
            keepGoing = scanner.nextLine().trim().equalsIgnoreCase("y");
        }
        System.out.println("Bye!");
    }

    // Keeps asking until the user types a number from 1 to MAX_SONGS (or presses Enter for 20)
    static int askCount(Scanner scanner) {
        while (true) {
            System.out.print("How many top songs to check? (1-" + MAX_SONGS + ", press Enter for 20): ");
            String input = scanner.nextLine().trim();
            if (input.isEmpty()) {
                return 20;
            }
            try {
                int count = Integer.parseInt(input);
                if (count >= 1 && count <= MAX_SONGS) {
                    return count;
                }
                System.out.println("Please enter a number from 1 to " + MAX_SONGS + ".");
            } catch (NumberFormatException e) {
                System.out.println("\"" + input + "\" isn't a number. Please enter a number from 1 to " + MAX_SONGS + ".");
            }
        }
    }

    // Does one full search: get songs + lyrics, ask the AI in batches, print ranked matches
    static void runSearch(String artist, int artistId, String search, int count) throws Exception {
        System.out.println("Looking up " + artist + "'s lyrics...");
        ArrayList<Song> songs = getTopSongs(artistId, count);

        // Get lyrics for every song, keeping only the songs that have lyrics
        ArrayList<Song> songsWithLyrics = new ArrayList<>();
        ArrayList<String> lyricsList = new ArrayList<>();
        ArrayList<String> noLyrics = new ArrayList<>();
        for (int i = 0; i < songs.size(); i++) {
            Song song = songs.get(i);
            // Progress counter: \r goes back to the start of the line so the number updates in place
            System.out.print("\rGetting lyrics " + (i + 1) + "/" + songs.size() + "...");
            String lyrics = getLyrics(song);
            if (lyrics.isEmpty()) {
                noLyrics.add(song.getTitle());
            } else {
                songsWithLyrics.add(song);
                lyricsList.add(lyrics);
            }
        }
        System.out.println();

        System.out.println("Checked " + songsWithLyrics.size() + " songs with lyrics.");
        if (!noLyrics.isEmpty()) {
            System.out.println("No lyrics found for " + noLyrics.size() + " songs: " + String.join(", ", noLyrics));
        }

        if (songsWithLyrics.isEmpty()) {
            System.out.println("Couldn't find lyrics for any of this artist's songs.");
            return;
        }

        // Ask the AI in batches so it stays accurate (too many songs at once makes it miss things)
        ArrayList<Song> matches = new ArrayList<>();
        int totalBatches = (songsWithLyrics.size() + BATCH_SIZE - 1) / BATCH_SIZE;
        for (int start = 0; start < songsWithLyrics.size(); start += BATCH_SIZE) {
            int end = Math.min(start + BATCH_SIZE, songsWithLyrics.size());
            ArrayList<Song> batchSongs = new ArrayList<>(songsWithLyrics.subList(start, end));
            ArrayList<String> batchLyrics = new ArrayList<>(lyricsList.subList(start, end));

            int batchNumber = start / BATCH_SIZE + 1;
            System.out.println("Asking the AI (batch " + batchNumber + "/" + totalBatches + ")...");
            String answer = askAI(buildPrompt(batchSongs, batchLyrics, search));
            if (answer.startsWith("ERROR")) {
                // Stop asking the AI, but keep whatever matches we already found
                System.out.println(answer);
                break;
            }
            addMatches(answer, batchSongs, matches);
        }

        // Backup check: if the search words literally appear in a lyric line, count it even if the AI missed it
        String keyword = getKeyword(search);
        for (int i = 0; i < songsWithLyrics.size(); i++) {
            Song song = songsWithLyrics.get(i);
            if (!matches.contains(song)) {
                String line = findLineWithKeyword(lyricsList.get(i), keyword);
                if (line != null) {
                    song.setMatchingLine(line);
                    matches.add(song);
                }
            }
        }

        // Sort matches from most to least popular
        matches.sort(Comparator.comparingInt(Song::getPopularityRank));

        if (matches.isEmpty()) {
            System.out.println("\nNo matching songs found.");
            return;
        }

        System.out.println("\nFound " + matches.size() + " matching songs (most popular first):");
        for (Song song : matches) {
            System.out.println("#" + song.getPopularityRank() + " " + song.getTitle() + " by " + song.getArtist());
            System.out.println("   \"" + song.getMatchingLine() + "\"");
            System.out.println("   " + song.getUrl());
        }
    }

    // Reads the AI's answer (lines like "3: <matching line>") and adds those songs to matches
    static void addMatches(String answer, ArrayList<Song> batchSongs, ArrayList<Song> matches) {
        for (String line : answer.split("\n")) {
            // Remove extra stuff the AI sometimes adds, like "**" or "SONG " before the number
            line = line.replace("*", "").replaceFirst("(?i)^song\\s*", "").trim();
            if (line.matches("\\d+:.*")) {
                int number = Integer.parseInt(line.substring(0, line.indexOf(":")));
                if (number >= 1 && number <= batchSongs.size()) {
                    Song song = batchSongs.get(number - 1);
                    if (!matches.contains(song)) {
                        // The AI sometimes writes "\n" between two lyric lines; show it as " / " instead
                        String matchingLine = line.substring(line.indexOf(":") + 1).trim().replace("\\n", " / ");
                        song.setMatchingLine(matchingLine);
                        matches.add(song);
                    }
                }
            }
        }
    }

    // Removes starter words like "mentions" so "mentions canada" becomes "canada"
    static String getKeyword(String search) {
        return search.toLowerCase()
                .replaceFirst("^(songs where he |songs where she |songs that )?(mentions|mention|says|talks about|disses)\\s+", "")
                .trim();
    }

    // Returns the first lyric line that contains the keyword (or null if none do)
    static String findLineWithKeyword(String lyrics, String keyword) {
        if (keyword.isEmpty()) {
            return null;
        }
        for (String line : lyrics.split("\n")) {
            if (line.toLowerCase().contains(keyword)) {
                return line.trim();
            }
        }
        return null;
    }

    // Sends a request to Genius and returns the JSON text
    static String get(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 401) {
            throw new Exception("Genius rejected your access token. Check GENIUS_ACCESS_TOKEN.");
        }
        if (response.statusCode() != 200) {
            throw new Exception("Genius request failed (status " + response.statusCode() + ").");
        }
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

    // Gets the artist's songs, most popular first, as Song objects.
    // Genius only gives 50 songs per "page", so this keeps loading pages until it has enough.
    static ArrayList<Song> getTopSongs(int artistId, int count) throws Exception {
        ArrayList<Song> songs = new ArrayList<>();
        int page = 1;
        int rank = 1;

        while (songs.size() < count) {
            String json = get("https://api.genius.com/artists/" + artistId
                    + "/songs?sort=popularity&per_page=50&page=" + page);

            JsonObject response = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("response");
            JsonArray songList = response.getAsJsonArray("songs");

            for (JsonElement element : songList) {
                if (songs.size() >= count) {
                    break;
                }
                JsonObject s = element.getAsJsonObject();
                String title = s.get("title").getAsString();
                String mainArtist = s.getAsJsonObject("primary_artist").get("name").getAsString();
                String url = s.get("url").getAsString();
                songs.add(new Song(title, mainArtist, url, rank));
                rank++;
            }

            // next_page is null when there are no more songs
            if (!response.has("next_page") || response.get("next_page").isJsonNull()) {
                break;
            }
            page++;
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

        // If LRCLIB has a problem, just treat it as "no lyrics" for this song
        if (response.statusCode() != 200) {
            return "";
        }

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

    // Puts a batch of songs' lyrics into one numbered prompt for the AI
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

        HttpResponse<String> response = null;
        for (int attempt = 1; attempt <= 4; attempt++) {
            response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 429) {
                break;
            }
            // Daily limit: waiting won't help, so stop right away
            if (response.body().contains("per day")) {
                return "ERROR: Daily AI limit reached. Try again tomorrow.";
            }
            // Per-minute limit: wait and try again
            System.out.println("Rate limit hit, waiting 20 seconds...");
            Thread.sleep(20000);
        }

        if (response.statusCode() == 429) {
            return "ERROR: AI is busy right now. Try again in a minute.";
        }
        if (response.statusCode() == 400 || response.statusCode() == 403) {
            return "ERROR: Gemini rejected the request. Check GEMINI_API_KEY.";
        }
        if (response.statusCode() != 200) {
            return "ERROR: AI request failed (status " + response.statusCode() + ").";
        }

        // Dig out the AI's answer: candidates[0].content.parts[0].text
        JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
        if (!json.has("candidates")) {
            return "ERROR: AI gave no answer.";
        }
        return json.getAsJsonArray("candidates").get(0).getAsJsonObject()
                .getAsJsonObject("content")
                .getAsJsonArray("parts").get(0).getAsJsonObject()
                .get("text").getAsString().trim();
    }
}