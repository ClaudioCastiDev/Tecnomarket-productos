package cl.duoc.pedidos360.productos.repository;

import cl.duoc.pedidos360.productos.model.PedidoProcesado;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PedidoProcesadoRepository extends JpaRepository<PedidoProcesado, Long> {
}
