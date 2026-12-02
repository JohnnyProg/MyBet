/**
 * Kafka event contracts shared between BetStream services.
 *
 * <p>This module must stay framework-free (no Spring, JPA or Kafka client types) so that any
 * service, including its {@code domain} layer, can depend on it. Every payload change is defined
 * here first, together with serialization tests, before producers or consumers are implemented.
 */
package pl.betstream.events;
