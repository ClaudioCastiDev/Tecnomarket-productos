package cl.duoc.pedidos360.productos.repository;

import cl.duoc.pedidos360.productos.model.Producto;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ProductoRepository extends JpaRepository<Producto, Long> {

	/** El pedido identifica el producto por nombre; se ignoran mayúsculas y minúsculas. */
	List<Producto> findByNombreIgnoreCase(String nombre);

	/**
	 * Descuenta stock en UNA sola sentencia SQL, y solo si alcanza.
	 * Es atómico: si llegan dos pedidos a la vez, la base de datos los ordena y el
	 * stock nunca queda negativo.
	 *
	 * @return filas actualizadas: 1 si se descontó, 0 si no había stock suficiente
	 */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("update Producto p set p.stock = p.stock - :cantidad where p.id = :id and p.stock >= :cantidad")
	int descontarStock(@Param("id") Long id, @Param("cantidad") int cantidad);
}
