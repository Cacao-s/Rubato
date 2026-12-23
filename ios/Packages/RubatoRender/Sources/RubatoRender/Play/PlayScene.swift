import RubatoCore

/// Everything one play frame needs: the game, the snapshot for this frame and the song time it will be seen at.
///
/// ```swift
/// let scene = PlayScene(game: game, silent: false)
/// scene.difficultyLabel = "難度 38"
/// game.snapshot(scene.frame, displayMs: ms)
/// scene.displayMs = ms
/// ```
public final class PlayScene {
    public let game: PlayGame
    public let silent: Bool
    public let frame: PlayGame.Frame
    public var difficultyLabel = ""
    public var silentLabel = ""
    /// Shown in place of the score while trying out a level that is being edited.
    public var trialLabel: String?
    public var displayMs = 0.0

    public init(game: PlayGame, silent: Bool) {
        self.game = game
        self.silent = silent
        frame = PlayGame.Frame(noteCount: game.notes.count)
    }
}
