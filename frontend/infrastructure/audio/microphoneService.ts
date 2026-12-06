/**
 * Mikrofon fuer die Spracheingabe. Automatische Lautstaerke, Rausch- und Echounterdrueckung
 * ausdruecklich anfordern (nicht jeder Browser setzt sie standardmaessig): Leise oder
 * verrauschte Aufnahmen verleiten die Spracherkennung zum Raten.
 */
export const startMicrophone = async () => {
  try {
    return await navigator.mediaDevices.getUserMedia({
      audio: {
        channelCount: 1,
        autoGainControl: true,
        noiseSuppression: true,
        echoCancellation: true,
      },
    });
  } catch (err) {
    // Geraet kann eine Einstellung nicht? Dann mit den Browser-Standards aufnehmen.
    if (err instanceof DOMException && err.name === "OverconstrainedError") {
      return navigator.mediaDevices.getUserMedia({ audio: true });
    }
    throw err;
  }
};
