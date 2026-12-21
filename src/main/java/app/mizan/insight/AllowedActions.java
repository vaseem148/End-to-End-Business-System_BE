package app.mizan.insight;

import app.mizan.insight.DocumentView.Action;
import app.mizan.insight.DocumentView.ActionView;
import app.mizan.shared.Actor;
import app.mizan.shared.Permission;
import java.util.ArrayList;
import java.util.List;

/**
 * What this person can do with this document now, so that the web app shows no button that leads to
 * an error. The services check the same rules again when the button is pressed.
 */
final class AllowedActions {
  /**
   * @param openPieces whether something is left to bill, or to credit
   * @param quantityDiffers whether a held bill asks for goods that have not arrived
   * @param byHand whether a journal entry was written by hand and is not a reversal
   */
  record Facts(
      DocumentKind kind,
      String status,
      long createdBy,
      long total,
      long open,
      boolean openPieces,
      boolean quantityDiffers,
      boolean byHand) {}

  private AllowedActions() {}

  static List<ActionView> of(Facts d, Actor actor) {
    var actions = new ArrayList<ActionView>();
    switch (d.kind()) {
      case QUOTATION -> {
        if (d.status().equals("OPEN") && can(actor, Permission.SALES_WRITE)) {
          add(actions, Action.ACCEPT, Action.DECLINE);
        }
      }
      case SALES_ORDER -> {
        if (d.status().equals("DRAFT") && can(actor, Permission.SALES_WRITE)) {
          add(actions, Action.CONFIRM);
        }
        if (d.status().equals("WAITING") && can(actor, Permission.INVOICE_WRITE)) {
          approval(actions, d, actor);
        }
        if (List.of("CONFIRMED", "PARTLY_DELIVERED").contains(d.status())
            && can(actor, Permission.STOCK_WRITE)) {
          add(actions, Action.DELIVER);
        }
        if (List.of("DRAFT", "WAITING", "CONFIRMED").contains(d.status())
            && can(actor, Permission.SALES_WRITE)) {
          add(actions, Action.CANCEL);
        }
      }
      case DELIVERY -> {
        if (d.status().equals("TO_INVOICE") && can(actor, Permission.INVOICE_WRITE)) {
          add(actions, Action.INVOICE);
        }
      }
      case INVOICE -> {
        if (can(actor, Permission.INVOICE_WRITE)) {
          if (d.open() > 0) add(actions, Action.RECEIVE_MONEY);
          if (d.openPieces()) add(actions, Action.CREDIT);
        }
      }
      case PURCHASE_ORDER -> {
        if (d.status().equals("WAITING") && actor.role().approvalLimit() > 0) {
          approval(actions, d, actor);
        }
        if (List.of("APPROVED", "PARTLY_RECEIVED").contains(d.status())
            && can(actor, Permission.STOCK_WRITE)) {
          add(actions, Action.RECEIVE_GOODS);
        }
        if (List.of("APPROVED", "PARTLY_RECEIVED", "RECEIVED").contains(d.status())
            && d.openPieces()
            && can(actor, Permission.BILL_WRITE)) {
          add(actions, Action.ENTER_BILL);
        }
        if (List.of("WAITING", "APPROVED").contains(d.status())
            && can(actor, Permission.PURCHASE_WRITE)) {
          add(actions, Action.CANCEL);
        }
      }
      case BILL -> {
        if (!can(actor, Permission.BILL_WRITE)) break;
        if (d.status().equals("HELD")) {
          add(actions, Action.MATCH_AGAIN);
          actions.add(
              new ActionView(
                  Action.ACCEPT_DIFFERENCE,
                  d.quantityDiffers() ? "not_billed_before_received" : null));
          add(actions, Action.REJECT);
        } else if (d.open() > 0) {
          add(actions, Action.PAY);
        }
      }
      case PAYROLL -> {
        if (d.status().equals("TO_PAY") && can(actor, Permission.PEOPLE_WRITE)) {
          add(actions, Action.PAY_SALARIES);
        }
        add(actions, Action.SALARY_FILE);
      }
      case JOURNAL -> {
        if (d.byHand() && d.status().equals("POSTED") && can(actor, Permission.LEDGER_WRITE)) {
          add(actions, Action.REVERSE);
        }
      }
      default -> {}
    }
    return actions;
  }

  private static void approval(List<ActionView> actions, Facts d, Actor actor) {
    String blocked =
        actor.id() == d.createdBy()
            ? "four_eyes"
            : d.total() > actor.role().approvalLimit() ? "above_limit" : null;
    actions.add(new ActionView(Action.APPROVE, blocked));
    actions.add(new ActionView(Action.REJECT, blocked));
  }

  private static boolean can(Actor actor, Permission permission) {
    return actor.role().can(permission);
  }

  private static void add(List<ActionView> list, Action... actions) {
    for (Action action : actions) list.add(new ActionView(action, null));
  }
}
