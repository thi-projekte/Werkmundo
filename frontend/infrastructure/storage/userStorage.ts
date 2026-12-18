import keycloak from "../auth/keycloakClient";

export function getUserScopedStorageKey(key: string): string {
  const subject = keycloak.subject;
  if (!subject) {
    throw new Error("Für den Zugriff auf kontobezogene Daten ist eine Anmeldung erforderlich.");
  }
  return `${key}:${encodeURIComponent(subject)}`;
}
