package cl.duoc.pedidos360.productos.service.exception;

/** El mensaje no se puede leer o le faltan datos obligatorios. */
public class EventoInvalidoException extends StockNoProcesableException {

	public EventoInvalidoException(String motivo) {
		super("Evento inválido: " + motivo);
	}
}
