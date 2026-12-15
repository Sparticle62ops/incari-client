// Motion Blur's pass (the renderer's side of `incari_motionblur`), as the Java client's
// `MotionBlur` and `motion_blur.fsh`: each pixel taken back to the world by its depth and this
// frame's camera, forward to the screen by the last frame's, and smeared along the way between
// with eight samples of a copy of the frame. One full-screen copy and one pass a frame while it's
// on; one atomic read while it's off. Render thread only: its state is a thread-local, never a
// lock.

use super::{WorldDrawn, incari_motionblur as m};
use glam::{DVec3, Mat4};
use std::cell::RefCell;

/// Horizon's depth is reversed and zero to one (wgpu's device z), so a depth value is its device
/// z as it is: Java's (scale, offset) of (1, 0).
const SHADER: &str = "
struct Info {
    // This frame's device coordinates to the last frame's clip space.
    reprojection: mat4x4<f32>,
    // This frame's device coordinates to the camera-relative world.
    inverse_view_projection: mat4x4<f32>,
    // x: how much of the movement to smear; y: the longest smear, in screen widths.
    params: vec4<f32>,
    // The camera-relative box kept sharp (the player in third person, who moves with the
    // camera): its corners; keep_min.w is 1 while there is one.
    keep_min: vec4<f32>,
    keep_max: vec4<f32>,
}
@group(0) @binding(0) var frame_copy: texture_2d<f32>;
@group(0) @binding(1) var world_depth: texture_depth_2d;
@group(0) @binding(2) var smooth_sampler: sampler;
@group(0) @binding(3) var<uniform> info: Info;

@vertex fn vs(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> {
    return vec4<f32>(vec2<f32>(f32((i << 1u) & 2u), f32(i & 2u)) * 2.0 - 1.0, 0.0, 1.0);
}

@fragment fn fs(@builtin(position) p: vec4<f32>) -> @location(0) vec4<f32> {
    let size = vec2<f32>(textureDimensions(frame_copy));
    let uv = p.xy / size;
    // The world's depth may be smaller than the frame (a lower resolution scale).
    let depth_size = vec2<i32>(textureDimensions(world_depth));
    let at = clamp(vec2<i32>(uv * vec2<f32>(depth_size)), vec2<i32>(0), depth_size - vec2<i32>(1));
    let z = textureLoad(world_depth, at, 0);
    // Texture coordinates run down, device y up.
    let here = vec4<f32>(uv.x * 2.0 - 1.0, 1.0 - uv.y * 2.0, z, 1.0);
    let before = info.reprojection * here;
    var velocity = vec2<f32>(0.0);
    var kept = false;
    if (info.keep_min.w > 0.5) {
        let world = info.inverse_view_projection * here;
        if (abs(world.w) > 1.0e-6) {
            let at_world = world.xyz / world.w;
            kept = all(at_world >= info.keep_min.xyz) && all(at_world <= info.keep_max.xyz);
        }
    }
    if (!kept && abs(before.w) > 1.0e-6) {
        let ndc = before.xy / before.w;
        let was = vec2<f32>(ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5);
        velocity = (uv - was) * info.params.x;
    }
    let length2 = dot(velocity, velocity);
    let longest = info.params.y;
    if (length2 > longest * longest) {
        velocity = velocity * (longest / sqrt(length2));
    }
    var color = vec3<f32>(0.0);
    for (var i = 0; i < 8; i = i + 1) {
        let t = f32(i) / 7.0 - 0.5;
        color = color + textureSampleLevel(frame_copy, smooth_sampler, uv + velocity * t, 0.0).rgb;
    }
    let alpha = textureLoad(frame_copy, vec2<i32>(p.xy), 0).a;
    return vec4<f32>(color / 8.0, alpha);
}
";

/// The uniform: the reprojection, its inverse view-projection, the params and the kept box,
/// 44 floats.
const INFO_SIZE: u64 = 176;

struct Blur {
    /// The format of the frame's view (the pipeline's target) and of its texture.
    format: wgpu::TextureFormat,
    texture_format: wgpu::TextureFormat,
    layout: wgpu::BindGroupLayout,
    pipeline: wgpu::RenderPipeline,
    sampler: wgpu::Sampler,
    info: wgpu::Buffer,
    copy: Option<Snapshot>,
    /// The last frame's camera-relative view and projection, and the camera.
    last: Option<(Mat4, DVec3)>,
    last_time: Option<horizon_os::time::Instant>,
    run: m::Run,
}

/// The frame copied out, at its size, and the bind group over it and the world's depth.
struct Snapshot {
    size: [u32; 2],
    texture: wgpu::Texture,
    view: wgpu::TextureView,
    group: Option<(wgpu::TextureView, wgpu::BindGroup)>,
}

thread_local! {
    static BLUR: RefCell<Option<Blur>> = const { RefCell::new(None) };
}

/// The hook's work: blur `world.color` in place. Off frees the textures.
pub fn apply(world: &mut WorldDrawn<'_>) {
    let strength = m::strength();
    BLUR.with(|cell| {
        let mut slot = cell.borrow_mut();
        if strength <= 0.0 {
            *slot = None;
            return;
        }
        let texture_format = world.color.format();
        if !slot
            .as_ref()
            .is_some_and(|b| b.format == world.color_format && b.texture_format == texture_format)
        {
            *slot = Some(Blur::new(world.device, world.color_format, texture_format));
        }
        if let Some(blur) = slot.as_mut() {
            blur.draw(world, strength);
        }
    });
}

impl Blur {
    fn new(
        device: &wgpu::Device,
        format: wgpu::TextureFormat,
        texture_format: wgpu::TextureFormat,
    ) -> Self {
        let entry = |binding, ty| wgpu::BindGroupLayoutEntry {
            binding,
            visibility: wgpu::ShaderStages::FRAGMENT,
            ty,
            count: None,
        };
        let layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("Incari motion blur"),
            entries: &[
                entry(
                    0,
                    wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Float { filterable: true },
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                ),
                entry(
                    1,
                    wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Depth,
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                ),
                entry(
                    2,
                    wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                ),
                entry(
                    3,
                    wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: wgpu::BufferSize::new(INFO_SIZE),
                    },
                ),
            ],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("Incari motion blur"),
            bind_group_layouts: &[Some(&layout)],
            ..Default::default()
        });
        let module = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("Incari motion blur"),
            source: wgpu::ShaderSource::Wgsl(SHADER.into()),
        });
        let pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("Incari motion blur"),
            layout: Some(&pipeline_layout),
            vertex: wgpu::VertexState {
                module: &module,
                entry_point: Some("vs"),
                compilation_options: Default::default(),
                buffers: &[],
            },
            primitive: Default::default(),
            depth_stencil: None,
            multisample: Default::default(),
            fragment: Some(wgpu::FragmentState {
                module: &module,
                entry_point: Some("fs"),
                compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState {
                    format,
                    blend: None,
                    write_mask: wgpu::ColorWrites::ALL,
                })],
            }),
            multiview_mask: None,
            cache: None,
        });
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("Incari motion blur"),
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            ..Default::default()
        });
        let info = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("Incari motion blur"),
            size: INFO_SIZE,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        Self {
            format,
            texture_format,
            layout,
            pipeline,
            sampler,
            info,
            copy: None,
            last: None,
            last_time: None,
            run: m::Run::default(),
        }
    }

    fn draw(&mut self, world: &mut WorldDrawn<'_>, strength: f32) {
        let now = horizon_os::time::Instant::now();
        let seconds = self
            .last_time
            .map_or(1.0 / 60.0, |last| now.duration_since(last).as_secs_f32());
        self.last_time = Some(now);
        let follows = self.run.follows(m::frames());

        // This frame's device coordinates -> camera-relative world -> the last camera's relative
        // world (moved by the camera's step) -> the last frame's clip space. Without TAA's
        // jitter, the same both frames, so it doesn't count as movement.
        let view_proj = world.view_proj;
        let camera = world.camera;
        let last = self.last.replace((view_proj, camera));
        let Some((last_view_proj, last_camera)) = last.filter(|_| follows) else {
            return;
        };
        let moved = camera - last_camera;
        if m::jumped(moved.to_array()) {
            return;
        }
        let inverse = view_proj.inverse();
        let reprojection = last_view_proj * Mat4::from_translation(moved.as_vec3()) * inverse;

        if !self.copy.as_ref().is_some_and(|c| c.size == world.size) {
            self.copy = Some(self.copy_for(world.device, world.size));
        }
        let Some(copy) = self.copy.as_mut() else {
            return;
        };
        if !copy
            .group
            .as_ref()
            .is_some_and(|(depth, _)| depth == world.depth)
        {
            let group = world.device.create_bind_group(&wgpu::BindGroupDescriptor {
                label: Some("Incari motion blur"),
                layout: &self.layout,
                entries: &[
                    wgpu::BindGroupEntry {
                        binding: 0,
                        resource: wgpu::BindingResource::TextureView(&copy.view),
                    },
                    wgpu::BindGroupEntry {
                        binding: 1,
                        resource: wgpu::BindingResource::TextureView(world.depth),
                    },
                    wgpu::BindGroupEntry {
                        binding: 2,
                        resource: wgpu::BindingResource::Sampler(&self.sampler),
                    },
                    wgpu::BindGroupEntry {
                        binding: 3,
                        resource: self.info.as_entire_binding(),
                    },
                ],
            });
            copy.group = Some((world.depth.clone(), group));
        }
        let Some((_, group)) = copy.group.as_ref() else {
            return;
        };

        let mut info = [0u8; INFO_SIZE as usize];
        let params = [m::scale(strength, seconds), m::LONGEST, 0.0, 0.0];
        // The kept box, camera-relative as the shader rebuilds the world.
        let (keep_min, keep_max) = m::keep().map_or(([0.0; 4], [0.0; 4]), |[low, high]| {
            let low = (DVec3::from_array(low) - camera).as_vec3();
            let high = (DVec3::from_array(high) - camera).as_vec3();
            (low.extend(1.0).to_array(), high.extend(0.0).to_array())
        });
        let floats = reprojection
            .to_cols_array()
            .into_iter()
            .chain(inverse.to_cols_array())
            .chain(params)
            .chain(keep_min)
            .chain(keep_max);
        for (bytes, value) in info.as_chunks_mut::<4>().0.iter_mut().zip(floats) {
            *bytes = value.to_le_bytes();
        }
        world.queue.write_buffer(&self.info, 0, &info);

        world.encoder.copy_texture_to_texture(
            world.color.as_image_copy(),
            copy.texture.as_image_copy(),
            wgpu::Extent3d {
                width: world.size[0],
                height: world.size[1],
                depth_or_array_layers: 1,
            },
        );
        let mut pass = world
            .encoder
            .begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some("Incari motion blur"),
                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                    view: world.color_view,
                    resolve_target: None,
                    depth_slice: None,
                    ops: wgpu::Operations {
                        load: wgpu::LoadOp::Load,
                        store: wgpu::StoreOp::Store,
                    },
                })],
                ..Default::default()
            });
        pass.set_pipeline(&self.pipeline);
        pass.set_bind_group(0, group, &[]);
        pass.draw(0..3, 0..1);
    }

    /// A copy target of `size`, read through a view in the frame view's format, so the samples
    /// are the colours as the frame's view holds them.
    fn copy_for(&self, device: &wgpu::Device, size: [u32; 2]) -> Snapshot {
        let view_formats = [self.format];
        let texture = device.create_texture(&wgpu::TextureDescriptor {
            label: Some("Incari motion blur"),
            size: wgpu::Extent3d {
                width: size[0].max(1),
                height: size[1].max(1),
                depth_or_array_layers: 1,
            },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: self.texture_format,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
            view_formats: if self.format == self.texture_format {
                &[]
            } else {
                &view_formats
            },
        });
        let view = texture.create_view(&wgpu::TextureViewDescriptor {
            format: Some(self.format),
            ..Default::default()
        });
        Snapshot {
            size,
            texture,
            view,
            group: None,
        }
    }
}
