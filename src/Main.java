import java.io.*;
import java.util.*;

/**
 * CSC201 Task 1 - Inventory & Profit Simulator
 * Reads commands from STDIN and prints output only on CHECK and PROFIT.
 * - FIFO for STOCK consumption (ORDER/EXPIRE)
 * - DISCOUNT is per-item and persistent until DISCOUNT_END
 * - RETURN reverses margin only for units sold at the given price (no stock added back)
 * - Any impossible action => PROFIT prints "Profit/Loss: NA"
 */
public class Main {

    static class Batch {
        int qty;
        double cost;
        Batch(int q, double c){ qty = q; cost = c; }
    }
    static class SoldChunk {
        int qty;
        double unitCost;
        double sellPrice; // effective price at time of sale (after discount)
        SoldChunk(int q, double c, double p){ qty = q; unitCost = c; sellPrice = p; }
    }

    // Data structures
    Map<String, Deque<Batch>> stock = new HashMap<>();         // per-item FIFO stock
    Map<String, Integer> discount = new HashMap<>();           // current discount % per item
    Map<String, Deque<SoldChunk>> sold = new HashMap<>();      // per-item ledger of sold chunks (for returns)
    Map<String, Integer> counts = new HashMap<>();             // quick total count per item

    boolean profitNA = false;
    double profit = 0.0;

    public static void main(String[] args) throws Exception {
        new Main().run();
    }

    void run() throws Exception {
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in));
        String line;
        while ((line = br.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty()) continue;
            String[] t = line.split("\\s+");
            String cmd = t[0].toUpperCase(Locale.ROOT);

            try {
                switch (cmd) {
                    case "STOCK":        doStock(t); break;
                    case "ORDER":        doOrder(t); break;
                    case "DISCOUNT":     doDiscount(t); break;
                    case "DISCOUNT_END": doDiscountEnd(t); break;
                    case "RETURN":       doReturn(t); break;
                    case "EXPIRE":       doExpire(t); break;
                    case "CHECK":        doCheck(); break;
                    case "PROFIT":       doProfit(); break;
                    default:
                        // Unknown command: ignore (lets files contain comments like "...")
                }
            } catch (Exception e) {
                // Semantic/parse errors => mark NA but keep processing to reach PROFIT.
                profitNA = true;
            }
        }
    }

    void doStock(String[] t) {
        String item = t[1];
        int qty = Integer.parseInt(t[2]);
        double cost = Double.parseDouble(t[3]);

        stock.computeIfAbsent(item, k -> new ArrayDeque<>()).addLast(new Batch(qty, cost));
        counts.put(item, counts.getOrDefault(item, 0) + qty);
    }

    void doDiscount(String[] t) {
        String item = t[1];
        int pct = Integer.parseInt(t[2]);
        int current = discount.getOrDefault(item, 0);
        // Keep the higher discount until DISCOUNT_END
        discount.put(item, Math.max(current, pct));
    }


    void doDiscountEnd(String[] t) {
        String item = t[1];
        discount.put(item, 0);
    }

    void doOrder(String[] t) {
        String item = t[1];
        int qty = Integer.parseInt(t[2]);
        double listPrice = Double.parseDouble(t[3]);
        int pct = discount.getOrDefault(item, 0);
        double effPrice = listPrice * (1.0 - (pct / 100.0));

        Deque<Batch> q = stock.get(item);
        if (q == null || totalQty(q) < qty) { profitNA = true; return; }

        int need = qty;
        while (need > 0) {
            Batch b = q.peekFirst();
            int take = Math.min(need, b.qty);

            // Profit: (effective sell price - cost) per unit.
            profit += (effPrice - b.cost) * take;

            // Record sold chunk for potential RETURN.
            sold.computeIfAbsent(item, k -> new ArrayDeque<>()).addLast(new SoldChunk(take, b.cost, effPrice));

            b.qty -= take;
            need -= take;
            counts.put(item, counts.getOrDefault(item, 0) - take);
            if (b.qty == 0) q.removeFirst();
        }
    }

    void doReturn(String[] t) {
        String item = t[1];
        int qty = Integer.parseInt(t[2]);
        double returnPrice = Double.parseDouble(t[3]);

        Deque<SoldChunk> ledger = sold.get(item);
        if (ledger == null) { profitNA = true; return; }

        // Pass 1: ensure enough units sold at this price exist
        int availableAtPrice = 0;
        for (SoldChunk sc : ledger)
            if (Math.abs(sc.sellPrice - returnPrice) <= 1e-9) availableAtPrice += sc.qty;
        if (availableAtPrice < qty) { profitNA = true; return; }

        // Pass 2: reverse margin, most recent matching first
        List<SoldChunk> arr = new ArrayList<>(ledger);
        int need = qty;
        for (int i = 0; i < arr.size() && need > 0; i++) {
            SoldChunk sc = arr.get(i);
            if (Math.abs(sc.sellPrice - returnPrice) > 1e-9) continue;
            int take = Math.min(need, sc.qty);
            profit -= (sc.sellPrice - sc.unitCost) * take; // reverse margin only
            sc.qty -= take;
            need -= take;
        }
        Deque<SoldChunk> rebuilt = new ArrayDeque<>();
        for (SoldChunk sc : arr) if (sc.qty > 0) rebuilt.addLast(sc);
        sold.put(item, rebuilt);
    }

    void doExpire(String[] t) {
        String item = t[1];
        int qty = Integer.parseInt(t[2]);

        Deque<Batch> q = stock.get(item);
        if (q == null || totalQty(q) < qty) { profitNA = true; return; }

        int need = qty;
        while (need > 0) {
            Batch b = q.peekFirst();
            int take = Math.min(need, b.qty);
            profit -= b.cost * take; // expiry loses cost
            b.qty -= take;
            need -= take;
            counts.put(item, counts.getOrDefault(item, 0) - take);
            if (b.qty == 0) q.removeFirst();
        }
    }

    void doCheck() {
        // Any order is allowed; sorted for stability.
        List<String> items = new ArrayList<>(counts.keySet());
        Collections.sort(items, String.CASE_INSENSITIVE_ORDER);
        for (String item : items) {
            int c = counts.getOrDefault(item, 0);
            if (c > 0) System.out.println(item + ": " + c);
        }
    }

    void doProfit() {
        if (profitNA) {
            System.out.println("Profit/Loss: NA");
        } else {
            System.out.printf(Locale.US, "Profit/Loss: $%.2f%n", round2(profit));
        }
    }

    static int totalQty(Deque<Batch> q){
        int s = 0; for (Batch b : q) s += b.qty; return s;
    }
    static double round2(double x){
        return Math.round(x * 100.0) / 100.0;
    }
}

