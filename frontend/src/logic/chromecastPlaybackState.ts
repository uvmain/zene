interface CastTrackEndState {
  mediaInfoIsNull: boolean
  playerIdle: boolean
  chromecastStopped: boolean
  idleReason: string | null
}

export function shouldAdvanceCastQueue(state: CastTrackEndState): boolean {
  return state.mediaInfoIsNull
    && state.playerIdle
    && !state.chromecastStopped
    && state.idleReason === 'FINISHED'
}
