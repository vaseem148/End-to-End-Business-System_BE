/**
 * The reading side: lists, documents with their trail, reports, checks, search. It reads the tables
 * of the other modules with plain SQL and never writes to them.
 */
@ApplicationModule(displayName = "Insight")
package app.mizan.insight;

import org.springframework.modulith.ApplicationModule;
