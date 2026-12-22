import keycloak from "./keycloakClient";
import { getCurrentUser } from "../api/userApi";

let activation: Promise<void> | null = null;
let activationSubject: string | undefined;

export function ensureApplicationRoles(): Promise<void> {
  const subject = keycloak.subject;
  if (activation && activationSubject === subject) return activation;
  activationSubject = subject;
  activation = (async () => {
    // Already-authorized sessions need no provisioning request on navigation.
    if (["OWNER", "EMPLOYEE", "ACCOUNTANT"].some(role => keycloak.hasRealmRole(role))) return;
    // /me is authenticated but does not require OWNER. It activates a verified
    // pending registration on the server. It never grants a role in the browser.
    await getCurrentUser();
    await keycloak.updateToken(-1);
    if (!["OWNER", "EMPLOYEE", "ACCOUNTANT"].some(role => keycloak.hasRealmRole(role))) {
      throw new Error("Deinem Konto fehlt eine Anwendungsrolle. Bitte lass deinen Handwerker-Zugang freischalten und melde dich erneut an.");
    }
  })().catch(error => {
    activation = null;
    throw error;
  });
  return activation;
}
