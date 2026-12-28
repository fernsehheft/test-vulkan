package io.github.fernsehheft.pyroclast.mc1201.entity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import org.junit.jupiter.api.Test;

class VertexPlanTest {
	/** The game says that these two formats are equal. */
	@Test
	void theOrderOfTheElementsCounts() {
		assertEquals(DefaultVertexFormat.POSITION_COLOR_TEX, DefaultVertexFormat.POSITION_TEX_COLOR);
		assertArrayEquals(new byte[] {VertexPlan.POSITION, VertexPlan.COLOR, VertexPlan.TEXTURE}, VertexPlan.of(DefaultVertexFormat.POSITION_COLOR_TEX).kinds);
		assertArrayEquals(new byte[] {VertexPlan.POSITION, VertexPlan.TEXTURE, VertexPlan.COLOR}, VertexPlan.of(DefaultVertexFormat.POSITION_TEX_COLOR).kinds);
	}

	@Test
	void paddingIsSkipped() {
		VertexPlan plan = VertexPlan.of(DefaultVertexFormat.NEW_ENTITY);
		assertEquals(VertexPlan.NORMAL, plan.kinds[5]);
		assertEquals(0, plan.next[5]);
		assertEquals(4, plan.advance[5]);
	}
}
