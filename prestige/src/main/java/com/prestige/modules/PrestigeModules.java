package com.prestige.modules;

import com.prestige.core.ModuleManager;
import com.prestige.core.PrestigeCore;

/**
 * Registers all 100 Prestige modules in specification order:
 * Combat 1–30, Movement 31–40, Visuals 41–50, Inventory 51–60,
 * Utility 61–75, World 76–85, Advanced 86–100.
 */
public final class PrestigeModules {
	private PrestigeModules() {
	}

	public static void registerAll(ModuleManager manager) {
		PrestigeCore.setManager(manager);

		// --- Combat (1–30) ---
		manager.register(new CombatModules.AutoMace());
		manager.register(new CombatModules.AutoTotem());
		manager.register(new CombatModules.AutoCrystal());
		manager.register(new CombatModules.AutoSword());
		manager.register(new CombatModules.AutoAxe());
		manager.register(new CombatModules.AutoShield());
		manager.register(new CombatModules.AutoArmor());
		manager.register(new CombatModules.AutoPotion());
		manager.register(new CombatModules.AutoPearl());
		manager.register(new CombatModules.AutoWeb());
		manager.register(new CombatModules.AutoTrap());
		manager.register(new CombatModules.AutoAnchor());
		manager.register(new CombatModules.AutoGap());
		manager.register(new CombatModules.AutoEat());
		manager.register(new CombatModules.AutoRefill());
		manager.register(new CombatModules.AutoSwap());
		manager.register(new CombatModules.AutoSprint());
		manager.register(new CombatModules.AutoWTap());
		manager.register(new CombatModules.AutoCrit());
		manager.register(new CombatModules.AutoShieldBreak());
		manager.register(new CombatModules.TriggerBot());
		manager.register(new CombatModules.AimAssist());
		manager.register(new CombatModules.TargetHUD());
		manager.register(new CombatModules.KillAura());
		manager.register(new CombatModules.Surround());
		manager.register(new CombatModules.HoleSnap());
		manager.register(new CombatModules.TotemCounter());
		manager.register(new CombatModules.CrystalPrediction());
		manager.register(new CombatModules.MacePrediction());
		manager.register(new CombatModules.ProjectilePrediction());

		// --- Movement (31–40) ---
		manager.register(new MovementModules.ElytraFly());
		manager.register(new MovementModules.Speed());
		manager.register(new MovementModules.Flight());
		manager.register(new MovementModules.Step());
		manager.register(new MovementModules.Spider());
		manager.register(new MovementModules.Jesus());
		manager.register(new MovementModules.NoFall());
		manager.register(new MovementModules.Freecam());
		manager.register(new MovementModules.AntiKnockback());
		manager.register(new MovementModules.Velocity());

		// --- Visuals (41–50) ---
		manager.register(new VisualModules.ESP());
		manager.register(new VisualModules.Tracers());
		manager.register(new VisualModules.Nametags());
		manager.register(new VisualModules.StorageESP());
		manager.register(new VisualModules.ChestFinder());
		manager.register(new VisualModules.XRay());
		manager.register(new VisualModules.EntityIndicators());
		manager.register(new VisualModules.PlayerHighlights());
		manager.register(new VisualModules.TrajectoryPreview());
		manager.register(new VisualModules.WorldInformation());

		// --- Inventory (51–60) ---
		manager.register(new InventoryModules.AutoInventory());
		manager.register(new InventoryModules.AutoLoot());
		manager.register(new InventoryModules.AutoTool());
		manager.register(new InventoryModules.AutoMine());
		manager.register(new InventoryModules.InventorySorting());
		manager.register(new InventoryModules.HotbarManager());
		manager.register(new InventoryModules.ArmorManager());
		manager.register(new InventoryModules.EquipmentManager());
		manager.register(new InventoryModules.ItemSearch());
		manager.register(new InventoryModules.DurabilityMonitor());

		// --- Utility (61–75) ---
		manager.register(new UtilityModules.AutoClicker());
		manager.register(new UtilityModules.CombatLogging());
		manager.register(new UtilityModules.ModuleManagerModule());
		manager.register(new UtilityModules.FriendSystem());
		manager.register(new UtilityModules.EnemyTracker());
		manager.register(new UtilityModules.Waypoints());
		manager.register(new UtilityModules.CoordinatesHUD());
		manager.register(new UtilityModules.DirectionHUD());
		manager.register(new UtilityModules.PotionHUD());
		manager.register(new UtilityModules.ArmorHUD());
		manager.register(new UtilityModules.FPSDisplay());
		manager.register(new UtilityModules.CPSDisplay());
		manager.register(new UtilityModules.PingDisplay());
		manager.register(new UtilityModules.ServerInformation());
		manager.register(new UtilityModules.SessionStatistics());

		// --- World (76–85) ---
		manager.register(new WorldModules.BlockInteraction());
		manager.register(new WorldModules.Scaffold());
		manager.register(new WorldModules.FastPlace());
		manager.register(new WorldModules.FastBreak());
		manager.register(new WorldModules.ReachDisplay());
		manager.register(new WorldModules.MiningAssistant());
		manager.register(new WorldModules.OreFinder());
		manager.register(new WorldModules.BlockOverlay());
		manager.register(new WorldModules.SchematicViewer());
		manager.register(new WorldModules.BuildingAssistant());

		// --- Advanced (86–100) ---
		manager.register(new AdvancedModules.PacketDiagnostics());
		manager.register(new AdvancedModules.NetworkMonitor());
		manager.register(new AdvancedModules.LatencyMonitor());
		manager.register(new AdvancedModules.PerformanceMonitor());
		manager.register(new AdvancedModules.MemoryMonitor());
		manager.register(new AdvancedModules.ConfigurationManager());
		manager.register(new AdvancedModules.ProfileManager());
		manager.register(new AdvancedModules.ThemeManager());
		manager.register(new AdvancedModules.NotificationManager());
		manager.register(new AdvancedModules.KeybindManager());
		manager.register(new AdvancedModules.CommandManagerModule());
		manager.register(new AdvancedModules.EventLogger());
		manager.register(new AdvancedModules.CrashDiagnostics());
		manager.register(new AdvancedModules.ModuleSearch());
		manager.register(new AdvancedModules.FeaturePresets());
		// --- BOB CLIENT Grim testing suite (Combat Testing 1-10) ---
		manager.register(new GrimTestModules.AttackTimingAnalyzer());
		manager.register(new GrimTestModules.CriticalHitValidation());
		manager.register(new GrimTestModules.MaceInteractionTester());
		manager.register(new GrimTestModules.ShieldInteractionTester());
		manager.register(new GrimTestModules.KnockbackConsistencyTester());
		manager.register(new GrimTestModules.CombatCooldownAnalyzer());
		manager.register(new GrimTestModules.EntityInteractionLogger());
		manager.register(new GrimTestModules.TargetSynchronizationTester());
		manager.register(new GrimTestModules.HitRegistrationAnalyzer());
		manager.register(new GrimTestModules.CombatDesyncDetector());
		// --- Movement Testing (11-20) ---
		manager.register(new GrimTestModules.MovementPredictionAnalyzer());
		manager.register(new GrimTestModules.SprintStateValidator());
		manager.register(new GrimTestModules.JumpPhysicsTester());
		manager.register(new GrimTestModules.VelocityConsistencyAnalyzer());
		manager.register(new GrimTestModules.ElytraPhysicsTester());
		manager.register(new GrimTestModules.StepValidationTester());
		manager.register(new GrimTestModules.CollisionDetectionAnalyzer());
		manager.register(new GrimTestModules.GroundStateValidator());
		manager.register(new GrimTestModules.FallDistanceAnalyzer());
		manager.register(new GrimTestModules.MovementDesyncDetector());
		// --- Packet Diagnostics (21-30) ---
		manager.register(new GrimTestModules.PacketSequenceLogger());
		manager.register(new GrimTestModules.PacketTimingAnalyzer());
		manager.register(new GrimTestModules.PacketFrequencyMonitor());
		manager.register(new GrimTestModules.PacketOrderValidator());
		manager.register(new GrimTestModules.KeepaliveMonitor());
		manager.register(new GrimTestModules.TransactionSyncTester());
		manager.register(new GrimTestModules.PositionUpdateLogger());
		manager.register(new GrimTestModules.RotationUpdateLogger());
		manager.register(new GrimTestModules.PacketLossSimulator());
		manager.register(new GrimTestModules.NetworkLatencySimulator());
		// --- Inventory Testing (31-38) ---
		manager.register(new GrimTestModules.InventorySyncTester());
		manager.register(new GrimTestModules.SlotValidationAnalyzer());
		manager.register(new GrimTestModules.ItemSwapConsistencyTester());
		manager.register(new GrimTestModules.OffhandSyncTester());
		manager.register(new GrimTestModules.ArmorUpdateAnalyzer());
		manager.register(new GrimTestModules.ContainerInteractionLogger());
		manager.register(new GrimTestModules.ItemUseTimingTester());
		manager.register(new GrimTestModules.InventoryDesyncDetector());
		// --- Grim Analysis (39-48 + Test Dashboard) ---
		manager.register(new GrimTestModules.DetectionEventLogger());
		manager.register(new GrimTestModules.FalsePositiveTracker());
		manager.register(new GrimTestModules.ViolationLevelMonitor());
		manager.register(new GrimTestModules.DetectionTimeline());
		manager.register(new GrimTestModules.TestScenarioManager());
		manager.register(new GrimTestModules.EvidenceRecorder());
		manager.register(new GrimTestModules.SessionReplay());
		manager.register(new GrimTestModules.DetectionComparison());
		manager.register(new GrimTestModules.TestResultExporter());
		manager.register(new GrimTestModules.ServerCompatibilityAnalyzer());
		manager.register(new GrimTestModules.TestDashboard());

	}
}
