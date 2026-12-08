package com.paqrap.ingesta;

import com.paqrap.model.Order;
import org.springframework.stereotype.Component;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class ArchivoPedidosStore {
    private final Map<String, List<Order>> storage = new ConcurrentHashMap<>();
    /** Mes de cada archivo (del nombre ventasAAAAMM); los archivos sin ese nombre no tienen entrada. */
    private final Map<String, YearMonth> meses = new ConcurrentHashMap<>();

    public void guardar(String archivoId, List<Order> pedidos) {
        storage.put(archivoId, pedidos);
    }

    public void guardar(String archivoId, List<Order> pedidos, YearMonth mes) {
        storage.put(archivoId, pedidos);
        if (mes != null) meses.put(archivoId, mes);
    }

    public YearMonth mes(String archivoId) {
        return meses.get(archivoId);
    }

    public List<Order> obtener(String archivoId) {
        return storage.get(archivoId);
    }
}
