import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

public class LostFoundServer {

    // ======================= Item (record) =======================
    static class Item {
        final int id;
        final String type, name, location, contact, description, photo;
        final int date;                      // yyyymmdd
        boolean claimed, deleted, resolved;   // resolved = a lost item that has been matched
        int linkedId;                         

        Item(int id, String type, String name, String location, int date,
             String contact, String description, String photo) {
            this.id = id; this.type = type; this.name = name; this.location = location;
            this.date = date; this.contact = contact; this.description = description;
            this.photo = photo;
        }

        String toJson() {
            return "{\"id\":" + id + ",\"type\":\"" + type + "\",\"name\":\"" + esc(name)
                 + "\",\"location\":\"" + esc(location) + "\",\"date\":" + date
                 + ",\"contact\":\"" + esc(contact) + "\",\"description\":\"" + esc(description)
                 + "\",\"photo\":\"" + esc(photo) + "\",\"claimed\":" + claimed
                 + ",\"resolved\":" + resolved + ",\"linkedId\":" + linkedId + "}";
        }
    }

    // ======================= Module 1: Singly linked list + linear search =======================
    static class ItemList {
        private class Node {
            Item item; Node next;
            Node(Item i) { item = i; }
        }
        private Node head;
        private int size;

        void insert(Item it) {                           // insert at end
            Node n = new Node(it);
            if (head == null) head = n;
            else {
                Node c = head;
                while (c.next != null) c = c.next;
                c.next = n;
            }
            size++;
        }

        boolean remove(int id) {                         // delete by ID
            Node prev = null, cur = head;
            while (cur != null && cur.item.id != id) { prev = cur; cur = cur.next; }
            if (cur == null) return false;
            if (prev == null) head = cur.next; else prev.next = cur.next;
            size--;
            return true;
        }

        Item[] toArray() {                               // copy in insertion order
            Item[] a = new Item[size];
            int i = 0;
            for (Node c = head; c != null; c = c.next) a[i++] = c.item;
            return a;
        }

        // Linear search: check every node (names are not sorted)
        List<Item> searchByName(String q) {
            List<Item> result = new ArrayList<>();
            String key = q.toLowerCase();
            for (Node c = head; c != null; c = c.next)
                if (c.item.name.toLowerCase().contains(key)) result.add(c.item);
            return result;
        }
    }

    // ======================= Module 2: Hashing (modulo + linear probing) =======================
    static class HashTable {
        static final int SIZE = 101;                     // prime size
        private final Item[] table = new Item[SIZE];

        private int hash(int key) { return key % SIZE; } // modulo division

        boolean insert(Item it) {
            int idx = hash(it.id);
            for (int p = 0; p < SIZE; p++) {
                if (table[idx] == null) { table[idx] = it; return true; }
                idx = (idx + 1) % SIZE;                  // linear probing
            }
            return false;
        }

        Item find(int id) {
            int idx = hash(id);
            for (int p = 0; p < SIZE && table[idx] != null; p++) {
                if (table[idx].id == id && !table[idx].deleted) return table[idx];
                idx = (idx + 1) % SIZE;
            }
            return null;
        }
    }

    // ======================= Module 3: Merge sort (by date) =======================
    static class MergeSort {
        static void sort(Item[] a, int lo, int hi) {
            if (lo >= hi) return;
            int mid = (lo + hi) / 2;
            sort(a, lo, mid);
            sort(a, mid + 1, hi);
            merge(a, lo, mid, hi);
        }

        private static void merge(Item[] a, int lo, int mid, int hi) {
            Item[] tmp = new Item[hi - lo + 1];
            int i = lo, j = mid + 1, k = 0;
            while (i <= mid && j <= hi)
                tmp[k++] = (a[i].date <= a[j].date) ? a[i++] : a[j++];   // stable
            while (i <= mid) tmp[k++] = a[i++];
            while (j <= hi)  tmp[k++] = a[j++];
            System.arraycopy(tmp, 0, a, lo, tmp.length);
        }
    }

    // ======================= Module 4: Array stack (undo) =======================
    static class ArrayStack {
        private final int[] data;
        private int top = -1;

        ArrayStack(int cap) { data = new int[cap]; }
        boolean isEmpty() { return top == -1; }
        boolean isFull()  { return top == data.length - 1; }
        void push(int x)  { if (!isFull()) data[++top] = x; }
        int pop()         { return isEmpty() ? -1 : data[top--]; }
    }

    // ======================= Module 5: Circular queue (claims) =======================
    static class CircularQueue {
        private final String[] q;
        private int front = 0, rear = -1, count = 0;

        CircularQueue(int cap) { q = new String[cap]; }
        boolean isEmpty() { return count == 0; }
        boolean isFull()  { return count == q.length; }
        int count()       { return count; }

        boolean enqueue(String s) {
            if (isFull()) return false;
            rear = (rear + 1) % q.length;
            q[rear] = s;
            count++;
            return true;
        }

        String dequeue() {
            if (isEmpty()) return null;
            String s = q[front];
            front = (front + 1) % q.length;
            count--;
            return s;
        }
    }

    // ======================= Shared state =======================
    static final ItemList list = new ItemList();
    static final HashTable hash = new HashTable();
    static final ArrayStack undo = new ArrayStack(200);
    static final CircularQueue claims = new CircularQueue(50);
    static int nextId = 1001;

    static Item addItem(String type, String name, String loc, int date,
                        String contact, String desc, String photo) {
        Item it = new Item(nextId++, type, name, loc, date, contact, desc, photo);
        list.insert(it);
        hash.insert(it);
        undo.push(it.id);
        return it;
    }

    static void seed() {
        addItem("FOUND", "Water Bottle", "Lab 3", 20261205, "Darshika", "Steel bottle with blue sticker", "");
        addItem("LOST", "Student ID card", "Canteen", 20261206, "9876543210", "Name printed on the front", "");
        addItem("LOST", "Black umbrella", "Admin block", 20261208, "ravi@campus.edu", "Large folding umbrella", "");
    }

    // ======================= Server =======================
    public static void main(String[] args) throws IOException {
        seed();
        HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);
        server.createContext("/api/", LostFoundServer::api);
        server.createContext("/", LostFoundServer::staticFiles);
        server.start();
        System.out.println("Server running. Open http://localhost:8080 in your browser (Ctrl+C to stop).");
    }

    static synchronized void api(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod();
        Map<String, String> p = parseForm(method.equals("GET")
                ? ex.getRequestURI().getRawQuery() : readBody(ex));
        try {
            switch (path + " " + method) {

                case "/api/items GET": {
                    Item[] arr = list.toArray();
                    if ("date".equals(p.get("sort"))) MergeSort.sort(arr, 0, arr.length - 1);
                    send(ex, 200, "{\"pending\":" + claims.count() + ",\"items\":"
                            + arrayJson(Arrays.asList(arr)) + "}");
                    break;
                }

                case "/api/items POST": {
                    String type = "FOUND".equals(p.get("type")) ? "FOUND" : "LOST";
                    String name = val(p, "name"), loc = val(p, "location"), contact = val(p, "contact");
                    if (name.isEmpty() || loc.isEmpty() || contact.isEmpty()) {
                        fail(ex, 400, "Name, location and contact are required."); break;
                    }
                    int date = parseDate(p.get("date"));
                    if (date == -1) { fail(ex, 400, "Please choose a valid date."); break; }
                    String photo = p.getOrDefault("photo", "");
                    if (!photo.startsWith("data:image/") || photo.length() > 700000) photo = "";

                    // If the found report is linked to a lost item, check that item first
                    int linkedId = toInt(p.getOrDefault("linkedId", "0"));
                    Item lost = null;
                    if (linkedId > 0) {
                        lost = hash.find(linkedId);
                        if (lost == null || !lost.type.equals("LOST") || lost.resolved || !type.equals("FOUND")) {
                            fail(ex, 400, "That lost item cannot be linked."); break;
                        }
                    }

                    Item it = addItem(type, name, loc, date, contact, val(p, "description"), photo);
                    if (lost != null) {
                        it.linkedId = lost.id;   // found item points to the lost item
                        lost.linkedId = it.id;   // lost item points back
                        lost.resolved = true;    // mark the lost item as matched
                    }
                    send(ex, 201, it.toJson());
                    break;
                }


                case "/api/search GET": {
                    send(ex, 200, "{\"items\":" + arrayJson(list.searchByName(p.getOrDefault("name", ""))) + "}");
                    break;
                }

                case "/api/lookup GET": {
                    Item it = hash.find(toInt(p.get("id")));
                    if (it == null) fail(ex, 404, "No item found with that ID.");
                    else send(ex, 200, it.toJson());
                    break;
                }

                case "/api/undo POST": {
                    int id = undo.pop();
                    if (id == -1) { fail(ex, 400, "Nothing to delete."); break; }
                    Item it = hash.find(id);
                    if (it != null) {
                        it.deleted = true;
                        if (it.linkedId > 0) {   // un-match the lost item if this found report is deleted
                            Item lost = hash.find(it.linkedId);
                            if (lost != null) { lost.resolved = false; lost.linkedId = 0; }
                        }
                    }
                    list.remove(id);
                    send(ex, 200, "{\"message\":\"Deleted the last added entry (ID " + id + ").\"}");
                    break;
                }

                case "/api/claims POST": {
                    int id = toInt(p.get("itemId"));
                    String who = val(p, "who");
                    if (who.isEmpty() || hash.find(id) == null) {
                        fail(ex, 400, "Enter a valid item ID and your name."); break;
                    }
                    claims.enqueue(id + ":" + who.replace(":", " "));
                    send(ex, 200, "{\"message\":\"Claim request queued.\",\"pending\":" + claims.count() + "}");
                    break;
                }

                case "/api/claims/process POST": {
                    String req = claims.dequeue();
                    if (req == null) { fail(ex, 400, "No pending claims."); break; }
                    String[] parts = req.split(":", 2);
                    int id = Integer.parseInt(parts[0]);
                    Item it = hash.find(id);
                    String msg;
                    if (it == null) msg = "Item " + id + " not found.";
                    else if (it.claimed) msg = "Item " + id + " was already claimed.";
                    else { it.claimed = true; msg = parts[1] + " claimed " + it.name + " (ID " + id + ")."; }
                    send(ex, 200, "{\"message\":\"" + esc(msg) + "\",\"pending\":" + claims.count() + "}");
                    break;
                }

                default:
                    fail(ex, 404, "Unknown API route.");
            }
        } catch (Exception e) {
            fail(ex, 500, "Server error: " + e.getMessage());
        }
    }

    // Serves index.html, style.css and app.js from the web folder
    static void staticFiles(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if (path.equals("/")) path = "/index.html";
        Path file = Paths.get("web", path).normalize();
        if (!file.startsWith("web") || !Files.isRegularFile(file)) {
            ex.sendResponseHeaders(404, -1);
            ex.close();
            return;
        }
        String type = path.endsWith(".css") ? "text/css"
                    : path.endsWith(".js") ? "application/javascript"
                    : "text/html; charset=utf-8";
        byte[] bytes = Files.readAllBytes(file);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    // ======================= Helpers =======================
    static void send(HttpExchange ex, int code, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }

    static void fail(HttpExchange ex, int code, String msg) throws IOException {
        send(ex, code, "{\"error\":\"" + esc(msg) + "\"}");
    }

    static String arrayJson(Collection<Item> items) {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (Item it : items) {
            if (!first) sb.append(",");
            sb.append(it.toJson());
            first = false;
        }
        return sb.append("]").toString();
    }

    static String readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static Map<String, String> parseForm(String s) {
        Map<String, String> m = new HashMap<>();
        if (s == null || s.isEmpty()) return m;
        for (String pair : s.split("&")) {
            int eq = pair.indexOf('=');
            if (eq < 0) continue;
            m.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                  URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return m;
    }

    static String val(Map<String, String> p, String key) {
        return p.getOrDefault(key, "").trim();
    }

    static int toInt(String s) {
        try { return Integer.parseInt(s.trim()); }
        catch (Exception e) { return -1; }
    }

    // Accepts yyyy-mm-dd or yyyymmdd and returns yyyymmdd, or -1 if invalid
    static int parseDate(String s) {
        if (s == null) return -1;
        String d = s.replace("-", "");
        if (!d.matches("\\d{8}")) return -1;
        int v = Integer.parseInt(d);
        int month = (v / 100) % 100, day = v % 100;
        return (month >= 1 && month <= 12 && day >= 1 && day <= 31) ? v : -1;
    }

    static String esc(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"':  sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n");  break;
                case '\r': sb.append("\\r");  break;
                case '\t': sb.append("\\t");  break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.toString();
    }
}